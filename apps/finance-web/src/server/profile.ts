import "server-only";
import { env } from "./env";
import { browserUrl } from "./oidc";
import { getSession, MAX_AGE_SECONDS } from "./session";

/** What the profile page shows about the current sign-in, and where Keycloak's own account pages live. */
export async function profileProps() {
  const session = await getSession();
  const signedInAt = session?.createdAt ?? Date.now();
  return { signedInAt, sessionEndsAt: signedInAt + MAX_AGE_SECONDS * 1000, accountUrl: browserUrl(`${env.issuer.replace(/\/$/, "")}/account`) };
}
