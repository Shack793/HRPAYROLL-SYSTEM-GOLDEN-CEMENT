#!/usr/bin/env node
/*
 * Builds every Golden Cement logo file from the official artwork, scripts/brand/source/golden-cement-logo.webp
 * (the eagle inside "GOLDEN CEMENT GHANA LTD.", on white).
 *
 *   node scripts/brand/build-logo.mjs
 *
 * Writes:
 *   apps/finance-web/public/brand/golden-cement-logo.webp         the full logo, transparent
 *   apps/finance-web/public/brand/golden-cement-emblem.webp       the eagle alone, for small spaces
 *   apps/finance-web/src/app/icon.png, apple-icon.png             browser tab and home-screen icons
 *   apps/finance-web/public/operations/assets/golden-cement-emblem.webp and the Keycloak copies
 *   infra/keycloak/themes/pms/login/resources/img/                sign-in logo and favicon
 *   apps/finance-api/src/main/resources/brand/golden-cement-logo.png   printed at the top of every PDF
 */
import { createRequire } from "node:module";
import { mkdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { bounds, cutout } from "./cutout.mjs";

const require = createRequire(import.meta.url);
const sharp = require("sharp");
const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, "../..");
const CREAM = "#fcf8ef";
const GOLD = "#d3ab6c"; // the logo's lettering, measured from the artwork

const art = await cutout(join(HERE, "source/golden-cement-logo.webp"));
const raw = (rgba) => sharp(rgba, { raw: { width: art.w, height: art.h, channels: 4 } });

/** Crops to the kept shapes with a margin, as a PNG buffer. */
async function crop(keep, margin) {
  const rgba = Buffer.from(art.rgba);
  for (let i = 0; i < art.w * art.h; i++) {
    const part = art.label[i] >= 0 ? art.parts[art.label[i]] : null;
    if (!part || !keep(part)) rgba[i * 4 + 3] = 0;
  }
  const [x0, y0, x1, y1] = bounds(art, keep);
  const cut = await raw(rgba).extract({ left: x0, top: y0, width: x1 - x0 + 1, height: y1 - y0 + 1 }).png().toBuffer();
  return sharp(cut).extend({ top: margin, bottom: margin, left: margin, right: margin, background: { r: 0, g: 0, b: 0, alpha: 0 } }).png().toBuffer();
}

const out = (rel) => { const p = join(REPO, rel); mkdirSync(dirname(p), { recursive: true }); return p; };
const logo = await crop(() => true, 12);
const emblem = await crop((p) => !p.lettering, 6);
const size = async (buf) => { const m = await sharp(buf).metadata(); return `${m.width}x${m.height}`; };

/** The eagle on a cream disc with a gold ring: icons and favicons. */
async function badge(px, { ring = true, square = false } = {}) {
  const r = px / 2;
  const disc = square
    ? `<svg xmlns="http://www.w3.org/2000/svg" width="${px}" height="${px}"><rect width="${px}" height="${px}" fill="${CREAM}"/></svg>`
    : `<svg xmlns="http://www.w3.org/2000/svg" width="${px}" height="${px}"><circle cx="${r}" cy="${r}" r="${r - 1}" fill="${CREAM}"/>${
        ring ? `<circle cx="${r}" cy="${r}" r="${r - px * 0.035}" fill="none" stroke="${GOLD}" stroke-width="${px * 0.03}"/>` : ""}</svg>`;
  const inner = Math.round(px * (square ? 0.78 : 0.74));
  const bird = await sharp(emblem).resize(inner, inner, { fit: "inside" }).png().toBuffer();
  const m = await sharp(bird).metadata();
  return sharp(Buffer.from(disc)).composite([{ input: bird, left: Math.round((px - m.width) / 2), top: Math.round((px - m.height) / 2) }]).png().toBuffer();
}

const writes = [
  ["apps/finance-web/public/brand/golden-cement-logo.webp", sharp(logo).webp({ quality: 90, alphaQuality: 100 })],
  ["apps/finance-web/public/brand/golden-cement-emblem.webp", sharp(emblem).webp({ quality: 90, alphaQuality: 100 })],
  ["apps/finance-web/public/operations/assets/golden-cement-emblem.webp", sharp(emblem).resize(240).webp({ quality: 88, alphaQuality: 100 })],
  ["infra/keycloak/themes/pms/login/resources/operations/assets/golden-cement-emblem.webp", sharp(emblem).resize(240).webp({ quality: 88, alphaQuality: 100 })],
  ["infra/keycloak/themes/pms/login/resources/img/golden-cement-logo.webp", sharp(logo).webp({ quality: 90, alphaQuality: 100 })],
  ["infra/keycloak/themes/pms/login/resources/img/favicon.png", sharp(await badge(128))],
  ["apps/finance-web/src/app/icon.png", sharp(await badge(256))],
  ["apps/finance-web/src/app/apple-icon.png", sharp(await badge(180, { square: true }))],
  // PDFs embed this in every stored document, so it is kept small: 420 px wide prints sharp at the logo's 64 pt.
  ["apps/finance-api/src/main/resources/brand/golden-cement-logo.png", sharp(logo).resize(420).png({ palette: true, quality: 95, effort: 10, compressionLevel: 9 })],
];
for (const [rel, img] of writes) {
  const info = await img.toFile(out(rel));
  console.log(`${rel}  ${info.width}x${info.height}  ${(info.size / 1024).toFixed(1)} KB`);
}
console.log("logo", await size(logo), "emblem", await size(emblem));
