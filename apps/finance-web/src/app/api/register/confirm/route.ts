import type { NextRequest } from "next/server";
import { clientIp } from "@/server/client-ip";
import { env } from "@/server/env";
import { crossSite, relay } from "@/server/public-forms";
import { rateLimit, tooMany } from "@/server/rate-limit";

/** Confirms a registration with the token from the e-mailed link (a button press, so link scanners can't confirm it). */
export async function POST(request: NextRequest) {
  const refused = crossSite(request);
  if (refused) return refused;
  const ip = clientIp(request.headers);
  const limit = await rateLimit("register-confirm", ip, 10);
  if (!limit.allowed) return tooMany(limit.retryAfter);
  const body = (await request.json().catch(() => null)) as { token?: unknown } | null;
  const token = typeof body?.token === "string" && /^[0-9a-f]{64}$/.test(body.token) ? body.token : "";
  const upstream = await fetch(`${env.apiUrl}/api/v1/public/registrations/confirm`, {
    method: "POST",
    headers: { "content-type": "application/json", "x-forwarded-for": ip },
    body: JSON.stringify({ token }),
    cache: "no-store",
    redirect: "manual",
  }).catch(() => null);
  return relay(upstream);
}

export const dynamic = "force-dynamic";
