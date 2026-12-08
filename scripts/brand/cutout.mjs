/*
 * Cuts the official Golden Cement logo out of its white background.
 *
 * Background is the near-white area connected to the image border, so the eagle's white head and
 * tail (enclosed by its outline) stay opaque. Edge pixels next to the background get an alpha from
 * how far they sit between white and the nearest solid colour, so the outline stays smooth on any
 * background. Returns RGBA pixels plus the split between the gold lettering and the eagle.
 */
import { createRequire } from "node:module";
const require = createRequire(import.meta.url);
const sharp = require("sharp");

export async function cutout(src) {
  const { data, info } = await sharp(src).ensureAlpha().raw().toBuffer({ resolveWithObject: true });
  const { width: w, height: h } = info;
  const n = w * h;
  const px = (i) => [data[i * 4], data[i * 4 + 1], data[i * 4 + 2]];
  const nearWhite = (i) => {
    const [r, g, b] = px(i);
    return Math.min(r, g, b) >= 238 && Math.max(r, g, b) - Math.min(r, g, b) <= 14;
  };

  // 1. Background: flood from the border through near-white pixels.
  const bg = new Uint8Array(n);
  const queue = new Int32Array(n);
  let head = 0, tail = 0;
  const push = (i) => { if (!bg[i] && nearWhite(i)) { bg[i] = 1; queue[tail++] = i; } };
  for (let x = 0; x < w; x++) { push(x); push((h - 1) * w + x); }
  for (let y = 0; y < h; y++) { push(y * w); push(y * w + w - 1); }
  while (head < tail) {
    const i = queue[head++], x = i % w, y = (i / w) | 0;
    if (x > 0) push(i - 1); if (x < w - 1) push(i + 1); if (y > 0) push(i - w); if (y < h - 1) push(i + w);
  }

  // 2. Alpha: background is clear; pixels within 2 px of it are unblended against white.
  const out = Buffer.alloc(n * 4);
  const whiteDist = (c) => 765 - c[0] - c[1] - c[2];
  for (let i = 0; i < n; i++) {
    const c = px(i);
    if (bg[i]) continue; // stays transparent black
    const x = i % w, y = (i / w) | 0;
    let edge = false, solid = c, solidD = whiteDist(c);
    for (let dy = -2; dy <= 2; dy++) for (let dx = -2; dx <= 2; dx++) {
      const xx = x + dx, yy = y + dy;
      if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue;
      const j = yy * w + xx;
      if (bg[j]) { if (Math.abs(dx) <= 1 && Math.abs(dy) <= 1) edge = true; continue; }
      const cj = px(j), d = whiteDist(cj);
      if (d > solidD) { solid = cj; solidD = d; }
    }
    let a = 255, col = c;
    if (edge) {
      const f = solid.map((v) => 255 - v), p = c.map((v) => 255 - v);
      const ff = f[0] * f[0] + f[1] * f[1] + f[2] * f[2];
      const t = ff ? Math.max(0, Math.min(1, (p[0] * f[0] + p[1] * f[1] + p[2] * f[2]) / ff)) : 1;
      a = Math.round(t * 255);
      col = solid;
    }
    out[i * 4] = col[0]; out[i * 4 + 1] = col[1]; out[i * 4 + 2] = col[2]; out[i * 4 + 3] = a;
  }

  // 3. Lettering vs eagle: connected shapes whose average colour is the logo gold are lettering.
  const label = new Int32Array(n).fill(-1);
  const parts = [];
  for (let s = 0; s < n; s++) {
    if (label[s] >= 0 || out[s * 4 + 3] < 24) continue;
    const id = parts.length; let sum = [0, 0, 0], count = 0, solidCount = 0;
    let minx = w, miny = h, maxx = 0, maxy = 0;
    head = 0; tail = 0; queue[tail++] = s; label[s] = id;
    while (head < tail) {
      const i = queue[head++], x = i % w, y = (i / w) | 0;
      if (out[i * 4 + 3] === 255) { sum[0] += out[i * 4]; sum[1] += out[i * 4 + 1]; sum[2] += out[i * 4 + 2]; solidCount++; }
      count++; minx = Math.min(minx, x); maxx = Math.max(maxx, x); miny = Math.min(miny, y); maxy = Math.max(maxy, y);
      for (let dy = -1; dy <= 1; dy++) for (let dx = -1; dx <= 1; dx++) {
        const xx = x + dx, yy = y + dy;
        if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue;
        const j = yy * w + xx;
        if (label[j] < 0 && out[j * 4 + 3] >= 24) { label[j] = id; queue[tail++] = j; }
      }
    }
    parts.push({ id, count, mean: sum.map((v) => (solidCount ? v / solidCount : 0)), box: [minx, miny, maxx, maxy] });
  }
  // The eagle is the largest shape (plus anything inside its outline); every other shape is lettering.
  const eagle = parts.reduce((a, b) => (b.count > a.count ? b : a));
  const inside = (p) => p.box[0] >= eagle.box[0] && p.box[1] >= eagle.box[1] && p.box[2] <= eagle.box[2] && p.box[3] <= eagle.box[3];
  for (const p of parts) p.lettering = !(p === eagle || inside(p));
  return { w, h, rgba: out, label, parts };
}

/** Bounding box of opaque pixels that pass the filter. */
export function bounds({ w, h, rgba, label, parts }, keep = () => true) {
  let minx = w, miny = h, maxx = 0, maxy = 0;
  for (let i = 0; i < w * h; i++) {
    if (rgba[i * 4 + 3] < 8 || label[i] < 0 || !keep(parts[label[i]])) continue;
    const x = i % w, y = (i / w) | 0;
    minx = Math.min(minx, x); maxx = Math.max(maxx, x); miny = Math.min(miny, y); maxy = Math.max(maxy, y);
  }
  return [minx, miny, maxx, maxy];
}
