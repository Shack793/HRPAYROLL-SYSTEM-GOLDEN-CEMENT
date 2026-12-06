"use client";

import "leaflet/dist/leaflet.css";
import { cn } from "@pms/ui";
import type * as Leaflet from "leaflet";
import { Factory, Maximize2, Minimize2, Scan } from "lucide-react";
import * as React from "react";
import type { LatLng } from "@/lib/fleet";
import { financePath } from "@/lib/paths";

/** A line on the map: a route, an alternative, or where a truck has been. */
export type MapLine = { id: string; points: LatLng[]; color?: string; weight?: number; dashed?: boolean; opacity?: number; title?: string; onClick?: () => void };

/** A point on the map. A truck shows its registration; a place its kind's colour. */
export type MapPin = {
  id: string; at: LatLng; kind?: "plant" | "place" | "truck" | "point" | "end"; label?: string; title?: string; color?: string; alert?: boolean;
  onClick?: () => void;
};

/** The factory at Tsopoli (Ningo-Prampram, Greater Accra): where the map opens before anything is on it. */
export const PLANT_START: LatLng = [5.8347, 0.2182];

export const MAP_COLORS = {
  route: "#1d4ed8", chosen: "#b45309", other: "#64748b", trail: "#7c3aed", off: "#dc2626", good: "#15803d", plant: "#92400e",
} as const;

type DrawnLine = { line: Leaflet.Polyline; shape: string; style: string; title?: string; onClick?: () => void };
type DrawnPin = { marker: Leaflet.Marker; look: string; at: LatLng; title?: string; onClick?: () => void; frame?: number };

/**
 * The fleet's map (OpenStreetMap tiles through this app's server, kept by the browser). Lines and pins are updated in place
 * when they change, so a refresh never redraws the map; a truck that moved glides to where it is now. The view fits
 * everything when {@code fitKey} changes. {@code follow} keeps that pin in view as it moves, unless the person has just moved
 * the map themselves. {@code onPick} receives a click on the map. The corner buttons go to the factory, show everything, and
 * fill the screen (Esc or the button again to leave; phones without full screen get the map over the whole page).
 */
export function FleetMap({ lines = [], pins = [], onPick, fitKey, follow, height = 420, className, label = "Map" }: {
  lines?: MapLine[]; pins?: MapPin[]; onPick?: (at: LatLng) => void; fitKey?: string | number; follow?: string | null; height?: number | string;
  className?: string; label?: string;
}) {
  const wrap = React.useRef<HTMLDivElement>(null);
  const box = React.useRef<HTMLDivElement>(null);
  const map = React.useRef<Leaflet.Map | null>(null);
  const lib = React.useRef<typeof Leaflet | null>(null);
  const drawnLines = React.useRef(new Map<string, DrawnLine>());
  const drawnPins = React.useRef(new Map<string, DrawnPin>());
  const touched = React.useRef(0);
  const pick = React.useRef(onPick);
  const [ready, setReady] = React.useState(false);
  const [full, setFull] = React.useState<"no" | "screen" | "page">("no");
  pick.current = onPick;

  React.useEffect(() => {
    let cancelled = false;
    let observer: ResizeObserver | null = null;
    const lineLayers = drawnLines.current;
    const pinLayers = drawnPins.current;
    import("leaflet").then((L) => {
      if (cancelled || !box.current || map.current) return;
      lib.current = L;
      // Lines on one canvas (fast with long routes and trails); pins stay as light HTML labels.
      const m = L.map(box.current, { center: PLANT_START, zoom: 11, zoomControl: true, attributionControl: true, preferCanvas: true });
      m.attributionControl.setPrefix(false);
      L.tileLayer(financePath("/api/map/tiles/{z}/{x}/{y}"), {
        maxZoom: 19, minZoom: 5,
        // Load while panning, keep a wider ring of tiles around the view, and don't fetch the in-between zoom levels.
        updateWhenIdle: false, updateWhenZooming: false, keepBuffer: 4,
        attribution: '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a> contributors',
      }).addTo(m);
      m.on("click", (e: Leaflet.LeafletMouseEvent) => pick.current?.([round(e.latlng.lat), round(e.latlng.lng)]));
      // A person moving the map: following a truck waits a while instead of pulling the view back.
      m.on("dragstart", () => { touched.current = Date.now(); });
      box.current.addEventListener("wheel", () => { touched.current = Date.now(); }, { passive: true });
      map.current = m;
      observer = new ResizeObserver(() => m.invalidateSize());
      observer.observe(box.current);
      setReady(true);
    });
    return () => {
      cancelled = true;
      observer?.disconnect();
      for (const p of pinLayers.values()) if (p.frame) cancelAnimationFrame(p.frame);
      lineLayers.clear();
      pinLayers.clear();
      map.current?.remove();
      map.current = null;
    };
  }, []);

  // Lines: changed in place, added and removed by id.
  React.useEffect(() => {
    const L = lib.current;
    const m = map.current;
    if (!ready || !L || !m) return;
    const drawn = drawnLines.current;
    const seen = new Set<string>();
    for (const line of lines) {
      if (line.points.length < 2) continue;
      seen.add(line.id);
      const style = { color: line.color ?? MAP_COLORS.route, weight: line.weight ?? 5, opacity: line.opacity ?? 0.85, dashArray: line.dashed ? "8 8" : undefined };
      const styleKey = `${style.color}|${style.weight}|${style.opacity}|${style.dashArray ?? ""}`;
      const shape = shapeOf(line.points);
      let d = drawn.get(line.id);
      if (!d) {
        const poly = L.polyline(line.points, { ...style, lineCap: "round", lineJoin: "round" });
        const entry: DrawnLine = { line: poly, shape, style: styleKey };
        poly.on("click", (e) => { if (entry.onClick) { L.DomEvent.stopPropagation(e); entry.onClick(); } });
        poly.addTo(m);
        drawn.set(line.id, entry);
        d = entry;
      } else {
        if (d.shape !== shape) { d.line.setLatLngs(line.points); d.shape = shape; }
        if (d.style !== styleKey) { d.line.setStyle(style); d.style = styleKey; }
      }
      if (d.title !== line.title) {
        if (!line.title) d.line.unbindTooltip();
        else if (d.line.getTooltip()) d.line.setTooltipContent(line.title);
        else d.line.bindTooltip(line.title, { sticky: true });
        d.title = line.title;
      }
      d.onClick = line.onClick;
    }
    for (const [id, d] of drawn) if (!seen.has(id)) { d.line.remove(); drawn.delete(id); }
  }, [ready, lines]);

  // Pins: a truck that moved glides there; a changed label redraws only that pin.
  React.useEffect(() => {
    const L = lib.current;
    const m = map.current;
    if (!ready || !L || !m) return;
    const drawn = drawnPins.current;
    const seen = new Set<string>();
    for (const pin of pins) {
      seen.add(pin.id);
      const look = `${pin.kind ?? ""}|${pin.label ?? ""}|${pin.color ?? ""}|${pin.alert ? 1 : 0}`;
      let d = drawn.get(pin.id);
      if (!d) {
        const marker = L.marker(pin.at, { icon: icon(L, pin), title: pin.title ?? pin.label, keyboard: !!pin.onClick, riseOnHover: true,
          zIndexOffset: pin.kind === "truck" ? 500 : 0 });
        const entry: DrawnPin = { marker, look, at: pin.at };
        marker.on("click", (e) => { if (entry.onClick) { L.DomEvent.stopPropagation(e); entry.onClick(); } });
        marker.addTo(m);
        drawn.set(pin.id, entry);
        d = entry;
      } else {
        if (d.look !== look) { d.marker.setIcon(icon(L, pin)); d.look = look; }
        if (d.at[0] !== pin.at[0] || d.at[1] !== pin.at[1]) {
          if (pin.kind === "truck") glide(d, pin.at);
          else d.marker.setLatLng(pin.at);
          d.at = pin.at;
        }
      }
      if (d.title !== pin.title) {
        if (!pin.title) d.marker.unbindTooltip();
        else if (d.marker.getTooltip()) d.marker.setTooltipContent(pin.title);
        else d.marker.bindTooltip(pin.title, { direction: "top", offset: [0, -14] });
        d.title = pin.title;
      }
      d.onClick = pin.onClick;
    }
    for (const [id, d] of drawn) if (!seen.has(id)) { if (d.frame) cancelAnimationFrame(d.frame); d.marker.remove(); drawn.delete(id); }
    // Keep the followed pin in view, unless the person moved the map in the last 20 seconds.
    const target = follow ? pins.find((p) => p.id === follow) : undefined;
    if (target && Date.now() - touched.current > 20_000 && !m.getBounds().pad(-0.15).contains(target.at)) {
      m.panTo(target.at, { animate: true, duration: 0.8 });
    }
  }, [ready, pins, follow]);

  const fitAll = React.useCallback(() => {
    const m = map.current;
    const L = lib.current;
    if (!m || !L) return;
    const all: LatLng[] = [...lines.filter((l) => l.points.length > 1).flatMap((l) => l.points), ...pins.map((p) => p.at)];
    if (all.length === 1) m.setView(all[0], 14);
    else if (all.length > 1) m.fitBounds(L.latLngBounds(all), { padding: [36, 36], maxZoom: 15 });
    else m.setView(PLANT_START, 11);
  }, [lines, pins]);

  React.useEffect(() => {
    if (ready) fitAll();
    // Only when asked: a refresh of the same trips keeps the view the person chose.
  }, [ready, fitKey]); // eslint-disable-line react-hooks/exhaustive-deps

  const plant = pins.find((p) => p.kind === "plant")?.at ?? PLANT_START;
  const toFactory = () => {
    touched.current = Date.now();
    map.current?.setView(plant, 15, { animate: true });
  };

  // Full screen: the browser's own where it can; otherwise (iPhones) the map covers the page until closed.
  const toggleFull = () => {
    const el = wrap.current;
    if (!el) return;
    if (full === "screen") { void document.exitFullscreen?.(); return; }
    if (full === "page") { setFull("no"); return; }
    if (el.requestFullscreen) el.requestFullscreen().then(() => setFull("screen")).catch(() => setFull("page"));
    else setFull("page");
  };
  React.useEffect(() => {
    const changed = () => setFull(document.fullscreenElement && document.fullscreenElement === wrap.current ? "screen" : "no");
    document.addEventListener("fullscreenchange", changed);
    return () => document.removeEventListener("fullscreenchange", changed);
  }, []);
  React.useEffect(() => {
    if (full !== "page") return;
    const esc = (e: KeyboardEvent) => { if (e.key === "Escape") setFull("no"); };
    const overflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    window.addEventListener("keydown", esc);
    return () => { window.removeEventListener("keydown", esc); document.body.style.overflow = overflow; };
  }, [full]);
  // The map takes its new size at once (zoom, drag and the tiles then work over the whole screen).
  React.useEffect(() => { map.current?.invalidateSize({ animate: false }); }, [full]);

  return (
    <div ref={wrap} className={cn("relative overflow-hidden border-border bg-[#f2efe9]", full === "page" ? "fixed inset-0 z-[2000] border-0" : "rounded-xl border",
      full === "screen" && "rounded-none border-0", className)} style={{ height: full === "no" ? height : full === "page" ? "100dvh" : "100%" }}>
      <div ref={box} className="fleet-map absolute inset-0" role="region" aria-label={label} />
      {!ready ? <p className="absolute inset-0 grid place-items-center text-[13px] text-faint">Loading the map…</p> : (
        <div className="absolute right-2.5 top-2.5 z-[1000] flex flex-col overflow-hidden rounded-[4px] border-2 border-black/20 bg-white bg-clip-padding">
          <MapButton label="Go to the factory" onClick={toFactory}><Factory /></MapButton>
          <MapButton label="Show everything on the map" onClick={() => { touched.current = 0; fitAll(); }}><Scan /></MapButton>
          <MapButton label={full === "no" ? "Full screen" : "Leave full screen"} onClick={toggleFull}>{full === "no" ? <Maximize2 /> : <Minimize2 />}</MapButton>
        </div>
      )}
    </div>
  );
}

function MapButton({ label, onClick, children }: { label: string; onClick: () => void; children: React.ReactNode }) {
  return (
    <button type="button" onClick={onClick} title={label} aria-label={label}
      className="grid size-[34px] place-items-center border-b border-[#ccc] text-[#333] last:border-b-0 hover:bg-[#f4f4f4] focus-visible:outline-2 focus-visible:outline-accent [&_svg]:size-4">
      {children}
    </button>
  );
}

/** Slides a pin from where it shows to {@code to} over about a second, so a truck's new position reads as movement. */
function glide(d: DrawnPin, to: LatLng) {
  if (d.frame) cancelAnimationFrame(d.frame);
  const from = d.marker.getLatLng();
  const far = Math.abs(from.lat - to[0]) > 0.2 || Math.abs(from.lng - to[1]) > 0.2;
  if (far || typeof requestAnimationFrame === "undefined" || document.visibilityState === "hidden") {
    d.marker.setLatLng(to);
    return;
  }
  const start = performance.now();
  const ms = 1200;
  const step = (now: number) => {
    const k = Math.min(1, (now - start) / ms);
    const e = k < 0.5 ? 2 * k * k : 1 - (-2 * k + 2) ** 2 / 2;
    d.marker.setLatLng([from.lat + (to[0] - from.lat) * e, from.lng + (to[1] - from.lng) * e]);
    d.frame = k < 1 ? requestAnimationFrame(step) : undefined;
  };
  d.frame = requestAnimationFrame(step);
}

/** A cheap fingerprint of a line's points: a changed route or a trail that grew gets redrawn, an identical one doesn't. */
function shapeOf(points: LatLng[]): string {
  const mid = points[points.length >> 1];
  const last = points[points.length - 1];
  return `${points.length}|${points[0][0]},${points[0][1]}|${mid[0]},${mid[1]}|${last[0]},${last[1]}`;
}

function icon(L: typeof Leaflet, pin: MapPin): Leaflet.DivIcon {
  const color = pin.color ?? (pin.kind === "plant" ? MAP_COLORS.plant : pin.kind === "truck" ? (pin.alert ? MAP_COLORS.off : MAP_COLORS.route)
    : pin.kind === "end" ? MAP_COLORS.good : pin.kind === "point" ? MAP_COLORS.chosen : "#0f766e");
  const text = escape(pin.label ?? "");
  if (pin.kind === "truck") {
    return L.divIcon({
      className: "fleet-pin", iconSize: undefined, iconAnchor: [0, 0],
      html: `<div style="transform:translate(-50%,-100%);display:flex;flex-direction:column;align-items:center">`
        + `<span style="background:${color};color:#fff;font:600 11px/1.2 ui-monospace,monospace;padding:3px 6px;border-radius:6px;white-space:nowrap;box-shadow:0 1px 4px rgba(0,0,0,.35)">${text}</span>`
        + `<span style="width:0;height:0;border-left:6px solid transparent;border-right:6px solid transparent;border-top:7px solid ${color}"></span></div>`,
    });
  }
  const size = pin.kind === "point" ? 12 : pin.kind === "plant" ? 18 : 16;
  return L.divIcon({
    className: "fleet-pin", iconSize: [size, size], iconAnchor: [size / 2, size / 2],
    html: `<span style="display:block;width:${size}px;height:${size}px;border-radius:${pin.kind === "plant" ? "4px" : "50%"};background:${color};border:2px solid #fff;box-shadow:0 1px 4px rgba(0,0,0,.4)"></span>`
      + (text ? `<span style="position:absolute;left:${size + 4}px;top:-2px;white-space:nowrap;font:600 11.5px/1.3 system-ui,sans-serif;color:#0b1b33;text-shadow:0 0 3px #fff,0 0 3px #fff">${text}</span>` : ""),
  });
}

function escape(s: string): string {
  return s.replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c] as string);
}

function round(v: number): number {
  return Math.round(v * 1e6) / 1e6;
}
