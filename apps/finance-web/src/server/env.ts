import "server-only";

import { readFileSync } from "node:fs";

/**
 * Settings from the environment. Any of them can instead come from a file named by NAME_FILE (for
 * example SESSION_SECRET_FILE=/run/secrets/session_secret), so secrets mounted by the secret store
 * never sit in the environment or the image.
 */
function value(name: string): string | undefined {
  const file = process.env[`${name}_FILE`];
  if (file) return readFileSync(file, "utf8").trim();
  return process.env[name];
}

/** A running production server insists on real values; development and `next build` use the defaults. */
const strict = process.env.NODE_ENV === "production" && process.env.NEXT_PHASE !== "phase-production-build";

function required(name: string, fallback?: string): string {
  const v = value(name) ?? (strict ? undefined : fallback);
  if (!v) throw new Error(`Missing environment variable ${name} (or ${name}_FILE)`);
  return v;
}

const sessionSecret = required("SESSION_SECRET", "development-only-secret-change-me-please-32");
if (strict && sessionSecret.length < 32) throw new Error("SESSION_SECRET must be at least 32 characters in production");
const appUrl = required("APP_URL", "http://localhost:3000").replace(/\/$/, "");
const moduleChooserUrl = value("MODULE_CHOOSER_URL")
  ?? (strict ? `${new URL(appUrl).origin}/` : "http://localhost:8000/");

export const env = {
  appUrl,
  moduleChooserUrl: new URL(moduleChooserUrl).toString(),
  // HR & Payroll's own address. In production it sits at /hr beside this app, so it is the module address; a
  // development machine can run HR on another port (HR_URL=http://localhost:8010/).
  hrUrl: new URL(value("HR_URL") ?? moduleChooserUrl).toString(),
  apiUrl: required("FINANCE_API_URL", "http://localhost:8080").replace(/\/$/, ""),
  issuer: required("OIDC_ISSUER", "http://localhost:8180/realms/pms"),
  // Where this server reaches Keycloak when browsers use another address, the one in OIDC_ISSUER (a tunnel).
  oidcInternalUrl: value("OIDC_INTERNAL_URL")?.replace(/\/$/, ""),
  clientId: required("OIDC_CLIENT_ID", "finance-web"),
  clientSecret: required("OIDC_CLIENT_SECRET", "finance-web-dev-secret"),
  sessionSecret,
  redisUrl: value("REDIS_URL"),
  secureCookies: (process.env.APP_URL ?? "").startsWith("https://"),
};
