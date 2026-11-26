import "server-only";

import { headers } from "next/headers";
import { redirect } from "next/navigation";
import { env } from "./env";
import { freshToken } from "./oidc";
import { getSession } from "./session";

/**
 * A server-side API call as the signed-in user (used by layouts to know who is there). No session:
 * sign in. The API says a second factor is required (staff, when the organisation requires one): go
 * to Keycloak for it, which also lets someone without an authenticator set one up, then come back.
 */
export async function serverApi<T>(path: string): Promise<T> {
  const back = (await headers()).get("x-pms-path") ?? "/";
  const returnTo = encodeURIComponent(back.startsWith("/") && !back.startsWith("//") ? back : "/");
  const session = await getSession();
  const token = session ? await freshToken(session) : null;
  if (!token) redirect(`/api/auth/login?returnTo=${returnTo}`);
  const res = await fetch(`${env.apiUrl}${path}`, { headers: { authorization: `Bearer ${token}` }, cache: "no-store" });
  if (res.status === 401) redirect(`/api/auth/login?returnTo=${returnTo}`);
  if (res.status === 403) {
    const problem = (await res.json().catch(() => ({}))) as { code?: string };
    if (problem.code === "MFA_REQUIRED") redirect(`/api/auth/login?mfa=1&returnTo=${returnTo}`);
  }
  if (!res.ok) throw new Error(`API ${path} answered ${res.status}`);
  return res.json() as Promise<T>;
}
