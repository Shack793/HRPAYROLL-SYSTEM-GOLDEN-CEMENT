# 3. Keycloak for identity, a backend-for-frontend for the browser

Status: accepted · 2026-11

## Decision
- Keycloak (realm `pms`) is the identity provider for every module of the plant system. Staff roles are realm roles; what each role may do is fixed in code (`RoleGrants`), so it cannot drift between environments.
- Other modules call finance with client-credentials tokens. Their permissions are client roles on `finance-api` (`billable-events.write`, `payments.write`, ...), checked as `SCOPE_finance.*`.
- The Next.js app signs users in with Authorization Code + PKCE as a confidential client. Tokens stay on the server; the browser holds only an HttpOnly session cookie, and calls the API through `/api/bff/*`, which adds the token and refreshes it.
- Sensitive approvals (budgets, period reopen, large write-offs) can require a fresh second-factor sign-in (`acr` 2), configured per approval rule.

## Consequences
No access token is reachable from page scripts. Sessions can be ended centrally (back-channel logout). Production must run Keycloak with OTP or WebAuthn required for finance roles.
