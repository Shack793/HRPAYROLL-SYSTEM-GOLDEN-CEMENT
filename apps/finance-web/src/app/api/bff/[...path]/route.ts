import { type NextRequest, NextResponse } from "next/server";
import { clientIp } from "@/server/client-ip";
import { env } from "@/server/env";
import { rateLimit, tooMany } from "@/server/rate-limit";
import { freshToken } from "@/server/oidc";
import { getSession } from "@/server/session";

/**
 * The backend-for-frontend. The browser calls /api/bff/api/v1/...; this adds the signed-in user's
 * access token (refreshing it when needed) and streams the API's answer back, including PDFs,
 * spreadsheets and Server-Sent Events. Only /api/v1 paths are forwarded.
 *
 * Writes must come from this site: the browser's Origin and Sec-Fetch-Site must agree, and the request
 * must carry the x-pms-csrf header, which a page on another site can't add without a CORS preflight
 * this app never grants. Each session gets 900 requests a minute.
 */
async function forward(request: NextRequest, ctx: { params: Promise<{ path: string[] }> }) {
  const { path } = await ctx.params;
  if (!path.every(safeSegment)) {
    return NextResponse.json({ title: "Not found", code: "NOT_FOUND" }, { status: 404 });
  }
  const target = "/" + path.map(encodeURIComponent).join("/");
  if (!target.startsWith("/api/v1/")) {
    return NextResponse.json({ title: "Not found", code: "NOT_FOUND" }, { status: 404 });
  }
  if (request.method !== "GET" && request.method !== "HEAD") {
    const origin = request.headers.get("origin");
    const site = request.headers.get("sec-fetch-site");
    const sameSite = (!origin || origin === new URL(env.appUrl).origin) && (!site || site === "same-origin" || site === "none");
    if (!sameSite || request.headers.get("x-pms-csrf") !== "1") {
      return NextResponse.json({ title: "Forbidden", detail: "Cross-site request refused.", code: "CSRF" }, { status: 403 });
    }
  }
  const session = await getSession();
  if (session) {
    const limit = await rateLimit("bff", session.id, 900);
    if (!limit.allowed) return tooMany(limit.retryAfter);
  }
  const token = session ? await freshToken(session) : null;
  if (!token) {
    return NextResponse.json({ title: "Signed out", detail: "Your session has ended. Sign in again.", code: "SESSION_EXPIRED" }, { status: 401 });
  }
  const headers = new Headers();
  headers.set("authorization", `Bearer ${token}`);
  if (session?.walletConfirmation) headers.set("x-wallet-confirmation", session.walletConfirmation);
  for (const h of ["content-type", "accept", "idempotency-key", "x-request-id", "last-event-id"]) {
    const v = request.headers.get(h);
    if (v) headers.set(h, v);
  }
  for (const h of ["idempotency-key", "x-request-id"]) {
    const v = request.headers.get(h);
    if (v && /^[A-Za-z0-9._:-]{8,100}$/.test(v)) headers.set(h, v);
  }
  headers.set("x-forwarded-for", clientIp(request.headers));
  const hasBody = !["GET", "HEAD"].includes(request.method);
  const upstream = await fetch(`${env.apiUrl}${target}${request.nextUrl.search}`, {
    method: request.method,
    headers,
    body: hasBody ? request.body : undefined,
    // @ts-expect-error Node fetch needs duplex for streamed request bodies
    duplex: hasBody ? "half" : undefined,
    signal: request.signal,
    cache: "no-store",
    redirect: "manual",
  });
  const out = new Headers();
  for (const h of ["content-type", "content-disposition", "x-request-id", "idempotent-replayed", "x-content-sha256"]) {
    const v = upstream.headers.get(h);
    if (v) out.set(h, v);
  }
  out.set("cache-control", "no-store");
  if (upstream.headers.get("content-type")?.includes("text/event-stream")) {
    out.set("x-accel-buffering", "no");
    out.set("connection", "keep-alive");
  }
  return new Response(upstream.body, { status: upstream.status, headers: out });
}

function safeSegment(segment: string): boolean {
  return segment.length > 0 && segment.length <= 200 && segment !== "." && segment !== ".." && !/[\/\\?#%\u0000-\u001f\u007f]/.test(segment);
}

export const GET = forward;
export const POST = forward;
export const PUT = forward;
export const PATCH = forward;
export const DELETE = forward;
export const dynamic = "force-dynamic";
