import "server-only";

import { decodeJwt, EncryptJWT, jwtDecrypt } from "jose";
import * as client from "openid-client";
import { env } from "./env";
import { type Session, store } from "./session";

let configPromise: Promise<client.Configuration> | null = null;

/**
 * This server's own requests to Keycloak. Served through a tunnel (OIDC_INTERNAL_URL set), the issuer is the
 * tunnel's address, so requests for it go to Keycloak on the internal address instead, saying which address
 * they act for (Keycloak trusts the forwarded headers), and the issuer, endpoints and tokens stay the tunnel's.
 */
function internalFetch(url: string, options: client.CustomFetchOptions): Promise<Response> {
  const target = new URL(url);
  const visible = new URL(env.issuer);
  if (!env.oidcInternalUrl || target.origin !== visible.origin) return fetch(url, options as RequestInit);
  const internal = new URL(env.oidcInternalUrl);
  target.protocol = internal.protocol;
  target.host = internal.host;
  const headers = new Headers(options.headers as HeadersInit);
  headers.set("x-forwarded-host", visible.host);
  headers.set("x-forwarded-proto", visible.protocol.replace(":", ""));
  return fetch(target.href, { ...(options as RequestInit), headers });
}

/** Keycloak's discovery document, fetched once. */
export function oidc(): Promise<client.Configuration> {
  const insecure = env.issuer.startsWith("http://") || !!env.oidcInternalUrl?.startsWith("http://");
  configPromise ??= client
    .discovery(new URL(env.issuer), env.clientId, env.clientSecret, undefined, {
      ...(insecure ? { execute: [client.allowInsecureRequests] } : {}),
      ...(env.oidcInternalUrl ? { [client.customFetch]: internalFetch } : {}),
    })
    .catch((e) => {
      configPromise = null;
      throw e;
    });
  return configPromise;
}

export const redirectUri = () => `${env.appUrl}/api/auth/callback`;

/**
 * Ends the person's Keycloak session from this server, so signing out needn't send the browser through Keycloak
 * (a second address and a fresh connection: the slowest part of signing out on a distant line). Keycloak then
 * signs them out of the other modules too. False when it couldn't be done here; the browser goes via Keycloak then.
 */
export async function endKeycloakSession(refreshToken: string | undefined): Promise<boolean> {
  if (!refreshToken) return false;
  try {
    const endpoint = (await oidc()).serverMetadata().end_session_endpoint;
    if (!endpoint) return false;
    const body = new URLSearchParams({ client_id: env.clientId, client_secret: env.clientSecret, refresh_token: refreshToken });
    const res = await internalFetch(endpoint, {
      method: "POST",
      headers: { "content-type": "application/x-www-form-urlencoded", accept: "application/json" },
      body: body.toString(),
      redirect: "manual",
      signal: AbortSignal.timeout(3000),
    } as client.CustomFetchOptions);
    return res.status === 204 || res.status === 200;
  } catch {
    return false;
  }
}

/* -------------------------------------------------------------- the short-lived sign-in transaction */

const key = () => new TextEncoder().encode(env.sessionSecret.padEnd(32, "0").slice(0, 32));

/** Account changes a signed-in user may start in Keycloak (application-initiated actions). */
export const ACCOUNT_ACTIONS = ["UPDATE_PROFILE", "UPDATE_PASSWORD", "CONFIGURE_TOTP", "webauthn-register"] as const;
export type AccountAction = (typeof ACCOUNT_ACTIONS)[number];

export type LoginTransaction = { verifier: string; state: string; nonce: string; returnTo: string; action?: AccountAction };

export async function sealTransaction(t: LoginTransaction): Promise<string> {
  return new EncryptJWT({ ...t }).setProtectedHeader({ alg: "dir", enc: "A256GCM" }).setIssuedAt().setExpirationTime("10m").encrypt(key());
}

export async function openTransaction(token: string): Promise<LoginTransaction | null> {
  try {
    const { payload } = await jwtDecrypt(token, key());
    return payload as unknown as LoginTransaction;
  } catch {
    return null;
  }
}

/* -------------------------------------------------------------- tokens to session */

type AccessClaims = { realm_access?: { roles?: string[] }; customer_id?: string | string[]; sid?: string };

export function sessionFromTokens(id: string, tokens: client.TokenEndpointResponse & client.TokenEndpointResponseHelpers, previous?: Session): Session {
  const access = decodeJwt(tokens.access_token) as AccessClaims & Record<string, unknown>;
  const idClaims = tokens.id_token ? tokens.claims() : undefined;
  const customer = Array.isArray(access.customer_id) ? access.customer_id[0] : access.customer_id;
  return {
    id,
    sub: String(idClaims?.sub ?? access.sub ?? previous?.sub),
    sid: (idClaims?.sid as string | undefined) ?? access.sid ?? previous?.sid,
    name: String(idClaims?.name ?? access.name ?? idClaims?.preferred_username ?? previous?.name ?? "User"),
    email: (idClaims?.email as string | undefined) ?? (access.email as string | undefined) ?? previous?.email,
    roles: access.realm_access?.roles ?? [],
    customerId: customer,
    accessToken: tokens.access_token,
    walletConfirmation: previous?.walletConfirmation,
    refreshToken: tokens.refresh_token ?? previous?.refreshToken,
    idToken: tokens.id_token ?? previous?.idToken,
    expiresAt: Date.now() + (tokens.expires_in ?? 300) * 1000,
    createdAt: previous?.createdAt ?? Date.now(),
    lastSeen: Date.now(),
  };
}

/** A usable access token, refreshed (and rotated) when it is about to expire. Null when the session is over. */
export async function freshToken(session: Session): Promise<string | null> {
  if (session.expiresAt - Date.now() > 30_000) return session.accessToken;
  if (!session.refreshToken) return null;
  try {
    const tokens = await client.refreshTokenGrant(await oidc(), session.refreshToken);
    const next = sessionFromTokens(session.id, tokens, session);
    const latest = await store.get(session.id);
    await store.set({ ...next, walletConfirmation: latest?.walletConfirmation ?? next.walletConfirmation });
    return next.accessToken;
  } catch {
    await store.delete(session.id);
    return null;
  }
}
