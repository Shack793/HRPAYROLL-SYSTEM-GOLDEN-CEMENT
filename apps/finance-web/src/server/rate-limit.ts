import "server-only";

import Redis from "ioredis";
import { env } from "./env";

/**
 * Fixed one-minute windows. With REDIS_URL the counts are shared by every instance; otherwise each
 * instance counts on its own (fine for one instance and for development).
 */
type Result = { allowed: boolean; remaining: number; retryAfter: number };

const holder = globalThis as unknown as { __pmsLimits?: Map<string, { minute: number; count: number }>; __pmsLimitRedis?: Redis };

export async function rateLimit(bucket: string, key: string, perMinute: number): Promise<Result> {
  const now = Date.now();
  const minute = Math.floor(now / 60_000);
  const retryAfter = Math.max(1, 60 - Math.floor((now / 1000) % 60));
  let count: number;
  if (env.redisUrl) {
    const redis = (holder.__pmsLimitRedis ??= new Redis(env.redisUrl, { maxRetriesPerRequest: 1 }));
    const k = `pms:limit:${bucket}:${key}:${minute}`;
    try {
      count = await redis.incr(k);
      if (count === 1) await redis.expire(k, 70);
    } catch {
      count = countHere(bucket, key, minute);
    }
  } else {
    count = countHere(bucket, key, minute);
  }
  return { allowed: count <= perMinute, remaining: Math.max(0, perMinute - count), retryAfter };
}

function countHere(bucket: string, key: string, minute: number): number {
  const map = (holder.__pmsLimits ??= new Map());
  const k = `${bucket}:${key}`;
  const w = map.get(k);
  if (!w || w.minute !== minute) map.set(k, { minute, count: 1 });
  else w.count++;
  if (map.size > 20_000) for (const [mk, mv] of map) if (mv.minute < minute) map.delete(mk);
  return map.get(k)!.count;
}

export function tooMany(retryAfter: number, json = true): Response {
  const headers = { "retry-after": String(retryAfter), "cache-control": "no-store" };
  return json
    ? Response.json({ title: "Too many requests", detail: `Too many requests in a short time. Try again in ${retryAfter} seconds.`, code: "RATE_LIMITED" },
        { status: 429, headers })
    : new Response(`Too many sign-in attempts from this address. Try again in ${retryAfter} seconds.`, { status: 429, headers: { ...headers, "content-type": "text/plain; charset=utf-8" } });
}
