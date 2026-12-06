import { mkdir, readFile, rename, stat, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { type NextRequest, NextResponse } from "next/server";
import { getSession } from "@/server/session";

/**
 * Map tiles for the fleet's maps, fetched by this server, so the pages' strict security policy (images from this site only)
 * stays as it is and the map provider sees one client, not every browser. Signed-in people only.
 *
 * Fast after the first look: each tile is kept in memory and on disk (MAP_TILE_CACHE_DIR, by default the system's temporary
 * folder) and the browser keeps it a week. A tile older than a week is still shown at once while a fresh copy is fetched
 * behind it; nobody waits for the provider twice for the same tile, and only a few tiles are fetched from it at a time.
 *
 * MAP_TILE_URL sets the provider ({z}/{x}/{y} in the address, {s} for a/b/c servers); the default is OpenStreetMap's tile
 * server, which allows light use with the attribution the map shows and asks clients to keep what they download, as this does.
 * A busier installation should point it at a paid or its own tile server.
 */
const TEMPLATE = process.env.MAP_TILE_URL ?? "https://tile.openstreetmap.org/{z}/{x}/{y}.png";
const USER_AGENT = process.env.MAP_TILE_USER_AGENT ?? "GoldenCementSmartProSys/1.0 (company fleet map)";
const DIR = process.env.MAP_TILE_CACHE_DIR ?? path.join(os.tmpdir(), "pms-map-tiles");
const WEEK = 7 * 24 * 3600;
const FRESH_MS = WEEK * 1000;
const KEEP_MS = 90 * 24 * 3600 * 1000;
const MEMORY_BYTES = 64 * 1024 * 1024;
const AT_ONCE = 8;

type Tile = { body: Uint8Array<ArrayBuffer>; type: string; at: number };
type Fetched = Tile | { status: 404 | 502 | 504 };

const memory = new Map<string, Tile>();
let memoryBytes = 0;
const pending = new Map<string, Promise<Fetched>>();
let active = 0;
const waiting: (() => void)[] = [];

function whole(v: string): number | null {
  return /^\d{1,7}$/.test(v) ? Number(v) : null;
}

export async function GET(_request: NextRequest, ctx: { params: Promise<{ z: string; x: string; y: string }> }) {
  if (!(await getSession())) {
    return NextResponse.json({ title: "Signed out", code: "SESSION_EXPIRED" }, { status: 401, headers: { "cache-control": "no-store" } });
  }
  const p = await ctx.params;
  const z = whole(p.z);
  const x = whole(p.x);
  const y = whole(p.y.replace(/\.png$/, ""));
  if (z === null || x === null || y === null || z > 19 || x >= 2 ** z || y >= 2 ** z) {
    return NextResponse.json({ title: "Not found", code: "NOT_FOUND" }, { status: 404, headers: { "cache-control": "no-store" } });
  }
  const key = `${z}/${x}/${y}`;
  const kept = memory.get(key) ?? (await fromDisk(key));
  if (kept && Date.now() - kept.at < KEEP_MS) {
    remember(key, kept);
    if (Date.now() - kept.at >= FRESH_MS) void fetchOnce(key, z, x, y); // shown now, refreshed behind it
    return image(kept);
  }
  const got = await fetchOnce(key, z, x, y);
  if ("body" in got) return image(got);
  return new NextResponse(null, { status: got.status, headers: { "cache-control": "no-store" } });
}

/** One fetch per tile at a time, however many people ask for it. */
function fetchOnce(key: string, z: number, x: number, y: number): Promise<Fetched> {
  let p = pending.get(key);
  if (!p) {
    p = upstream(key, z, x, y).finally(() => pending.delete(key));
    pending.set(key, p);
  }
  return p;
}

async function upstream(key: string, z: number, x: number, y: number): Promise<Fetched> {
  if (active >= AT_ONCE) await new Promise<void>((resolve) => waiting.push(resolve));
  active++;
  try {
    const url = TEMPLATE.replace("{s}", "abc"[(x + y) % 3]).replace("{z}", String(z)).replace("{x}", String(x)).replace("{y}", String(y));
    const res = await fetch(url, {
      headers: { "user-agent": USER_AGENT, accept: "image/png,image/*;q=0.8" },
      signal: AbortSignal.timeout(8000),
      cache: "no-store",
    });
    const type = res.headers.get("content-type") ?? "";
    if (!res.ok || !type.startsWith("image/")) return { status: res.status === 404 ? 404 : 502 };
    const tile: Tile = { body: new Uint8Array(await res.arrayBuffer()), type, at: Date.now() };
    remember(key, tile);
    void toDisk(key, tile);
    return tile;
  } catch {
    return { status: 504 };
  } finally {
    active--;
    waiting.shift()?.();
  }
}

/** Most recently used last; the oldest go once the memory share is used up. */
function remember(key: string, tile: Tile) {
  const before = memory.get(key);
  if (before) {
    memory.delete(key);
    memoryBytes -= before.body.byteLength;
  }
  memory.set(key, tile);
  memoryBytes += tile.body.byteLength;
  while (memoryBytes > MEMORY_BYTES && memory.size > 1) {
    const [oldest, t] = memory.entries().next().value as [string, Tile];
    memory.delete(oldest);
    memoryBytes -= t.body.byteLength;
  }
}

function file(key: string) {
  return path.join(DIR, `${key}.tile`);
}

async function fromDisk(key: string): Promise<Tile | null> {
  try {
    const f = file(key);
    const [buf, info] = await Promise.all([readFile(f), stat(f)]);
    if (!buf.byteLength) return null;
    const body = new Uint8Array(buf.byteLength);
    body.set(buf);
    return { body, type: sniff(body), at: info.mtimeMs };
  } catch {
    return null;
  }
}

async function toDisk(key: string, tile: Tile) {
  try {
    const f = file(key);
    await mkdir(path.dirname(f), { recursive: true });
    const tmp = `${f}.${process.pid}.${Date.now()}.part`;
    await writeFile(tmp, tile.body);
    await rename(tmp, f);
  } catch {
    // A full or read-only disk only means the tile is fetched again later.
  }
}

function sniff(b: Uint8Array): string {
  if (b[0] === 0xff && b[1] === 0xd8) return "image/jpeg";
  if (b[0] === 0x52 && b[1] === 0x49 && b[2] === 0x46 && b[3] === 0x46 && b[8] === 0x57 && b[9] === 0x45) return "image/webp";
  return "image/png";
}

function image(t: Tile) {
  return new NextResponse(t.body, {
    status: 200,
    headers: {
      "content-type": t.type, "content-length": String(t.body.byteLength), "x-content-type-options": "nosniff",
      "cache-control": `private, max-age=${WEEK}, stale-while-revalidate=${4 * WEEK}`,
    },
  });
}

export const dynamic = "force-dynamic";
