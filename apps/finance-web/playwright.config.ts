import { defineConfig } from "@playwright/test";

/**
 * End-to-end smoke tests against a running stack (Postgres, Keycloak, finance-api, finance-web).
 * Locally they use the installed Google Chrome; in CI set PW_CHANNEL=chromium after `npx playwright install chromium`.
 */
export default defineConfig({
  testDir: "./e2e",
  timeout: 60_000,
  fullyParallel: false,
  retries: 0,
  reporter: [["list"]],
  outputDir: process.env.PW_OUTPUT ?? "test-results",
  use: {
    baseURL: process.env.APP_URL ?? "http://localhost:3000",
    channel: process.env.PW_CHANNEL ?? "chrome",
    headless: true,
    viewport: { width: 1440, height: 900 },
    locale: "en-GB",
    timezoneId: "Africa/Accra",
  },
});
