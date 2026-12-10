import { describe, expect, it } from "vitest";
import { googleMapsUrl, type LatLng } from "./fleet";

// A straight run from the plant at Tsopoli towards Tema, about 30 km, in 100 steps.
const route: LatLng[] = Array.from({ length: 101 }, (_, i) => [5.8347 - i * 0.0019, 0.2182 - i * 0.0021] as LatLng);

function parts(url: string) {
  const u = new URL(url);
  return { base: `${u.origin}${u.pathname}`, q: Object.fromEntries(u.searchParams) };
}

describe("googleMapsUrl", () => {
  it("gives the office directions from the start, through evenly spread points, to the end", () => {
    const { base, q } = parts(googleMapsUrl(route, { stops: 3 })!);
    expect(base).toBe("https://www.google.com/maps/dir/");
    expect(q.api).toBe("1");
    expect(q.origin).toBe("5.834700,0.218200");
    expect(q.destination).toBe("5.644700,0.008200");
    expect(q.travelmode).toBe("driving");
    expect(q.dir_action).toBeUndefined();
    const via = q.waypoints.split("|");
    expect(via).toHaveLength(3);
    // a quarter, half and three quarters of the way (within one step of the route)
    via.forEach((p, k) => expect(Math.abs(Number(p.split(",")[0]) - route[25 * (k + 1)][0])).toBeLessThanOrEqual(0.0019 + 1e-9));
  });

  it("starts the driver's navigation from the phone, along what is left of the route", () => {
    const { q } = parts(googleMapsUrl(route, { navigate: true, from: route[60] })!);
    expect(q.origin).toBeUndefined();
    expect(q.dir_action).toBe("navigate");
    // every point passed lies ahead of the truck
    for (const p of q.waypoints.split("|")) expect(Number(p.split(",")[0])).toBeLessThan(route[60][0]);
  });

  it("leads back to the plant the other way round", () => {
    const { q } = parts(googleMapsUrl(route, { navigate: true, back: true })!);
    expect(q.destination).toBe("5.834700,0.218200");
  });

  it("passes the points the API chose, only those still ahead of the truck", () => {
    const chosen: LatLng[] = [route[20], route[55], route[80]];
    expect(parts(googleMapsUrl(route, { points: chosen })!).q.waypoints).toBe("5.796700,0.176200|5.730200,0.102700|5.682700,0.050200");
    const { q } = parts(googleMapsUrl(route, { navigate: true, from: route[60], points: chosen })!);
    expect(q.waypoints).toBe("5.682700,0.050200");
    // none left ahead: straight to the end
    expect(parts(googleMapsUrl(route, { navigate: true, from: route[90], points: chosen })!).q.waypoints).toBeUndefined();
    // the API found none needed: no points, rather than spread ones
    expect(parts(googleMapsUrl(route, { points: [] })!).q.waypoints).toBeUndefined();
  });

  it("takes at most nine points, none on a short way, and nothing without a route", () => {
    expect(parts(googleMapsUrl(route, { stops: 20 })!).q.waypoints.split("|")).toHaveLength(9);
    expect(parts(googleMapsUrl(route.slice(0, 5), { stops: 3 })!).q.waypoints).toBeUndefined();
    expect(googleMapsUrl([route[0]])).toBeNull();
  });
});
