// Unknown API addresses: a plain 404, and a 429 for an address that keeps guessing.
import { type NextRequest, NextResponse } from "next/server";
import { clientIp } from "@/server/client-ip";
import { rateLimit, tooMany } from "@/server/rate-limit";

export const dynamic = "force-dynamic";

async function unknown(request: NextRequest) {
  const limit = await rateLimit("unknown-path", clientIp(request.headers), 30);
  if (!limit.allowed) return tooMany(limit.retryAfter);
  return NextResponse.json({ title: "Not found", code: "NOT_FOUND" }, { status: 404, headers: { "cache-control": "no-store" } });
}

export const GET = unknown;
export const POST = unknown;
export const PUT = unknown;
export const PATCH = unknown;
export const DELETE = unknown;
export const OPTIONS = unknown;
