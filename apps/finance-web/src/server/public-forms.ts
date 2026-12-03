import "server-only";

import { env } from "./env";

/**
 * For the public forms (distributor registration): a write must come from this site, just as the
 * backend-for-frontend requires: the browser's Origin and Sec-Fetch-Site agree and the request carries
 * the x-pms-csrf header, which a page on another site can't add without a CORS preflight.
 */
export function crossSite(request: Request): Response | null {
  const origin = request.headers.get("origin");
  const site = request.headers.get("sec-fetch-site");
  // An Origin header is scheme, host and port only; the app's address also carries its /finance path.
  const sameSite = (!origin || origin === new URL(env.appUrl).origin) && (!site || site === "same-origin" || site === "none");
  if (sameSite && request.headers.get("x-pms-csrf") === "1") return null;
  return Response.json({ title: "Forbidden", detail: "Cross-site request refused.", code: "CSRF" }, { status: 403 });
}

/** The API's answer, passed on as it is (its messages are written for people), never cached. */
export async function relay(upstream: Response | null): Promise<Response> {
  if (!upstream) {
    return Response.json({ title: "Unavailable", detail: "Registration is not available right now. Try again shortly.", code: "UNAVAILABLE" },
      { status: 503, headers: { "cache-control": "no-store" } });
  }
  return new Response(await upstream.text(), {
    status: upstream.status,
    headers: { "content-type": upstream.headers.get("content-type") ?? "application/json", "cache-control": "no-store" },
  });
}
