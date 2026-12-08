import type { NextRequest } from "next/server";
import { clientIp } from "@/server/client-ip";
import { env } from "@/server/env";
import { crossSite, relay } from "@/server/public-forms";
import { rateLimit, tooMany } from "@/server/rate-limit";

/** The documents (up to 18 MB together, as the form keeps them) and the form's fields; the API takes up to 25 MB. */
const MAX_BYTES = 20 * 1024 * 1024;

/** The public distributor sign-up: the form and its documents go to the API, which e-mails the confirmation link. */
export async function POST(request: NextRequest) {
  const refused = crossSite(request);
  if (refused) return refused;
  const ip = clientIp(request.headers);
  const limit = await rateLimit("register", ip, 5);
  if (!limit.allowed) return tooMany(limit.retryAfter);
  const type = request.headers.get("content-type") ?? "";
  const length = Number(request.headers.get("content-length") ?? "0");
  if (!type.startsWith("multipart/form-data") || !length || length > MAX_BYTES) {
    return Response.json({ title: "Bad request", detail: "Attach the documents as files of up to 5 MB each, 18 MB together.", code: "BAD_REQUEST" }, { status: 400 });
  }
  const upstream = await fetch(`${env.apiUrl}/api/v1/public/registrations`, {
    method: "POST",
    headers: { "content-type": type, "content-length": String(length), "x-forwarded-for": ip },
    body: request.body,
    // @ts-expect-error Node fetch needs duplex for streamed request bodies
    duplex: "half",
    cache: "no-store",
    redirect: "manual",
    signal: request.signal,
  }).catch(() => null);
  return relay(upstream);
}

export const dynamic = "force-dynamic";
