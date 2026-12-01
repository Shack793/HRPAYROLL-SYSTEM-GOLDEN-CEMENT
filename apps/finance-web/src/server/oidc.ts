import "server-only";

import { decodeJwt, EncryptJWT, jwtDecrypt } from "jose";
import * as client from "openid-client";
import { env } from "./env";
import { type Session, store } from "./session";

let configPromise: Promise<client.Configuration> | null = null;

/**
 * A Keycloak address as this server should call it. With OIDC_INTERNAL_URL set (a tunnel or proxy in front of a
 * local stack), requests for the public address go to the internal one instead; the browser keeps the public one.
 */
export function serverUrl(url: string): string {
  if (!env.oidcInternalUrl) return url;
  const target = new URL(url);
  if (target.origin !== new URL(env.issuer).origin) return url;
  const internal = new URL(env.oidcInternalUrl);
  target.protocol = internal.protocol;
  target.host = internal.host;
  return target.href;
}

/** Keycloak's discovery document, fetched once. Tokens are still checked against the public issuer. */
export function oidc(): Promise<client.Configuration> {
  const insecure = env.issuer.startsWith("http://") || !!env.oidcInternalUrl?.startsWith("http://");
  configPromise ??= client
    .discovery(new URL(env.issuer), env.clientId, env.clientSecret, undefined, {
      ...(insecure ? { execute: [client.allowInsecureRequests] } : {}),
      ...(env.oidcInternalUrl ? { [client.customFetch]: (url: string, options: client.CustomFetchOptions) => fetch(serverUrl(url), options as RequestInit) } : {}),
    })
    .catch((e) => {
      configPromise = null;
      throw e;
    });
  return configPromise;
}

export const redirectUri = () => `${env.appUrl}/api/auth/callback`;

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
    await store.set(next);
    return next.accessToken;
  } catch {
    await store.delete(session.id);
    return null;
  }
}
