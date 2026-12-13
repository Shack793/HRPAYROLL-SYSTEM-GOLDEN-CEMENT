#!/usr/bin/env node
/*
 * Builds the eagle watermark printed behind every Golden Cement document, from the logo at the top of those documents
 * (apps/finance-api/src/main/resources/brand/golden-cement-wordmark.png).
 *
 *   node scripts/brand/build-watermark.mjs
 *
 * The eagle alone (the lettering around it dropped), in one brand ink whose strength follows the drawing: dark feathers
 * a little stronger, the white head and tail lighter, so it reads as an engraving rather than a grey blot. The faintness
 * is baked into the image, flattened onto white paper: no transparency, so it prints the same on any printer or viewer and the
 * text over it stays crisp and readable. Behind everything on a white page, a JPEG looks the same as a cut-out and stays small.
 *
 * Writes:
 *   apps/finance-api/src/main/resources/brand/golden-cement-watermark.jpg   behind every PDF page
 *   apps/finance-web/public/brand/golden-cement-watermark.jpg              behind the printed weighbridge ticket
 *   apps/finance-api/src/main/resources/brand/golden-cement-letterhead.png  the logo at the top of every PDF: the same
 *     artwork trimmed of its empty right half and sized for print, so each stored document stays small
 */
import { createRequire } from "node:module";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const require = createRequire(import.meta.url);
const sharp = require("sharp");
const REPO = join(dirname(fileURLToPath(import.meta.url)), "../..");

const INK = [143, 97, 26];   // #8f611a, the gold-brown of the document numbers
const STRONGEST = 0.10;      // the darkest feathers: a tint, well clear of the 9 pt text over it
const LIGHTEST = 0.32;       // the white head and tail, as a share of the strongest, so the eagle keeps its shape
const WIDTH = 760;           // ~120 mm on the page: about 160 dpi, plenty for a tint

const { data, info } = await sharp(join(REPO, "apps/finance-api/src/main/resources/brand/golden-cement-wordmark.png"))
  .ensureAlpha().raw().toBuffer({ resolveWithObject: true });
const { width: w, height: h } = info;
const n = w * h;
const solid = (i) => data[i * 4 + 3] >= 24;

// Connected shapes: the eagle is the largest; anything inside its outline is part of it; the rest is lettering.
const label = new Int32Array(n).fill(-1);
const parts = [];
const queue = new Int32Array(n);
for (let s = 0; s < n; s++) {
  if (label[s] >= 0 || !solid(s)) continue;
  const id = parts.length;
  let head = 0, tail = 0, count = 0, x0 = w, y0 = h, x1 = 0, y1 = 0;
  queue[tail++] = s; label[s] = id;
  while (head < tail) {
    const i = queue[head++], x = i % w, y = (i / w) | 0;
    count++; x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
    for (let dy = -1; dy <= 1; dy++) for (let dx = -1; dx <= 1; dx++) {
      const xx = x + dx, yy = y + dy;
      if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue;
      const j = yy * w + xx;
      if (label[j] < 0 && solid(j)) { label[j] = id; queue[tail++] = j; }
    }
  }
  parts.push({ count, box: [x0, y0, x1, y1] });
}
const eagle = parts.reduce((a, b) => (b.count > a.count ? b : a));
const [ex0, ey0, ex1, ey1] = eagle.box;
const keep = parts.map((p) => p === eagle || (p.box[0] >= ex0 && p.box[1] >= ey0 && p.box[2] <= ex1 && p.box[3] <= ey1));

// One ink; its strength follows how dark the drawing is there, times the drawing's own edge alpha.
const out = Buffer.alloc(n * 4);
for (let i = 0; i < n; i++) {
  if (label[i] < 0 || !keep[label[i]]) continue;
  const [r, g, b, a] = [data[i * 4], data[i * 4 + 1], data[i * 4 + 2], data[i * 4 + 3]];
  const dark = 1 - (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
  const strength = STRONGEST * (LIGHTEST + (1 - LIGHTEST) * dark) * (a / 255);
  out[i * 4] = INK[0]; out[i * 4 + 1] = INK[1]; out[i * 4 + 2] = INK[2];
  out[i * 4 + 3] = Math.round(strength * 255);
}

const pad = 4;
const left = Math.max(0, ex0 - pad), top = Math.max(0, ey0 - pad);
const mark = sharp(out, { raw: { width: w, height: h, channels: 4 } })
  .extract({ left, top, width: Math.min(w, ex1 + pad + 1) - left, height: Math.min(h, ey1 + pad + 1) - top })
  .resize({ width: WIDTH, kernel: "lanczos3" });
const jpg = await mark.flatten({ background: "#ffffff" }).jpeg({ quality: 86, mozjpeg: true, chromaSubsampling: "4:4:4" }).toBuffer();
for (const rel of ["apps/finance-api/src/main/resources/brand/golden-cement-watermark.jpg", "apps/finance-web/public/brand/golden-cement-watermark.jpg"]) {
  const meta = await sharp(jpg).toFile(join(REPO, rel));
  console.log(`${rel}  ${meta.width}x${meta.height}  ${(meta.size / 1024).toFixed(1)} KB`);
}

// The letterhead logo: trimmed to the seal and 340 px wide (over 400 dpi at the 20 mm it prints).
const letterhead = await sharp(join(REPO, "apps/finance-api/src/main/resources/brand/golden-cement-wordmark.png"))
  .trim({ threshold: 1 }).resize({ width: 340, kernel: "lanczos3" })
  .png({ compressionLevel: 9, effort: 10, palette: true, quality: 95, dither: 0 }).toBuffer();
{
  const rel = "apps/finance-api/src/main/resources/brand/golden-cement-letterhead.png";
  const meta = await sharp(letterhead).toFile(join(REPO, rel));
  console.log(`${rel}  ${meta.width}x${meta.height}  ${(meta.size / 1024).toFixed(1)} KB`);
}
