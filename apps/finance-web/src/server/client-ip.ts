/**
 * The caller's address. In production the reverse proxy overwrites X-Forwarded-For with the address it
 * saw, so the last entry is the one to trust; anything to its left was sent by the browser and is
 * ignored. Without a proxy (development) this is the local address.
 */
export function clientIp(headers: Headers): string {
  const chain = (headers.get("x-forwarded-for") ?? "").split(",").map((s) => s.trim()).filter(Boolean);
  const ip = chain.at(-1) ?? headers.get("x-real-ip") ?? "127.0.0.1";
  return /^[0-9a-fA-F:.]{2,45}$/.test(ip) ? ip : "127.0.0.1";
}
