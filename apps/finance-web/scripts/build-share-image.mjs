#!/usr/bin/env node
/*
 * Draws the link-preview ("featured") image shown when the app's address is shared on WhatsApp,
 * Teams, Slack, LinkedIn, X and the like: 1200 x 630, the brand wordmark over the Tsopoli plant at blue
 * hour. The wordmark and headline sit in the centre so a square crop (WhatsApp's small preview) still
 * reads. Uses the real wordmark paths from src/components/brand.tsx and the theme's Geist font.
 *
 *   cd apps/finance-web && node scripts/build-share-image.mjs
 * Writes public/share/golden-cement-preview.jpg (and a PNG copy for inspection in the scratch folder
 * given as the first argument, if any).
 */
import { chromium } from "@playwright/test";
import { execFileSync } from "node:child_process";
import { readFileSync, statSync, writeFileSync, mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const WEB = join(dirname(fileURLToPath(import.meta.url)), "..");
const REPO = join(WEB, "../..");
const brand = readFileSync(join(WEB, "src/components/brand.tsx"), "utf8");
const path = (name) => brand.match(new RegExp(`const ${name} = "([^"]+)"`))[1];
const font = join(REPO, "infra/keycloak/themes/pms/login/resources/fonts/Geist-Variable.woff2");
const photo = join(REPO, "infra/keycloak/themes/pms/login/resources/operations/assets/plant-blue-hour.webp");

const html = `<!doctype html><html><head><meta charset="utf-8"><style>
@font-face { font-family: Geist; src: url("file://${font}") format("woff2"); font-weight: 100 900; }
* { margin: 0; box-sizing: border-box; }
body { width: 1200px; height: 630px; overflow: hidden; font-family: Geist, sans-serif; background: #0b2219; }
.photo { position: absolute; inset: 0; background: url("file://${photo}") center 62% / cover no-repeat; filter: saturate(1.05) brightness(.95); }
.shade { position: absolute; inset: 0;
  background:
    radial-gradient(ellipse 60% 70% at 50% 42%, rgba(9,27,20,.93) 0%, rgba(9,27,20,.86) 45%, rgba(9,27,20,.55) 75%, rgba(9,27,20,.35) 100%),
    linear-gradient(180deg, rgba(8,24,18,.55) 0%, rgba(8,24,18,0) 30%, rgba(8,24,18,0) 62%, rgba(8,24,18,.9) 100%); }
.frame { position: absolute; inset: 22px; border: 1px solid rgba(217,173,79,.28); border-radius: 22px; }
.wrap { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; text-align: center; padding-top: 58px; }
.wordmark { width: 300px; height: auto; color: #eef2e6; filter: drop-shadow(0 6px 18px rgba(0,0,0,.45)); }
.eyebrow { margin-top: 18px; color: #d9ad4f; font-size: 15px; font-weight: 600; letter-spacing: .32em; }
h1 { margin-top: 18px; color: #f3f5ec; font-size: 58px; font-weight: 650; letter-spacing: -.02em; line-height: 1.04; text-shadow: 0 4px 24px rgba(0,0,0,.4); }
h1 span { color: #e6c46f; }
.sub { margin-top: 16px; color: #c3d1c0; font-size: 22px; font-weight: 450; letter-spacing: -.005em; }
.chips { margin-top: 30px; display: flex; gap: 12px; }
.chip { padding: 10px 18px; border-radius: 999px; border: 1px solid rgba(217,173,79,.45); background: rgba(12,34,25,.72); color: #e9eedf; font-size: 17px; font-weight: 550; }
.chip b { color: #e6c46f; font-weight: 650; margin-right: 6px; }
.foot { position: absolute; left: 0; right: 0; bottom: 44px; display: flex; justify-content: center; align-items: center; gap: 14px; color: #9fb19c; font-size: 15px; letter-spacing: .08em; }
.foot i { display: block; width: 46px; height: 1px; background: #c8963a; opacity: .8; }
</style></head><body>
<div class="photo"></div><div class="shade"></div><div class="frame"></div>
<div class="wrap">
  <svg class="wordmark" viewBox="-30.2 13.8 288.0 158.3" role="img" aria-label="Golden Cement">
    <defs><linearGradient id="g" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#f6e4ab"/><stop offset=".5" stop-color="#e1bb65"/><stop offset="1" stop-color="#b68b3e"/></linearGradient></defs>
    <path d="${path("SCRIPT")}" fill="url(#g)"/>
    <path d="${path("CAPS")}" fill="currentColor"/>
    <path d="${path("RULES")}" stroke="#d9ad4f" stroke-width="1.6" stroke-linecap="round" fill="none"/>
  </svg>
  <p class="eyebrow">GHANA LTD. · TSOPOLI</p>
  <h1>Finance, Billing <span>&amp;</span> Sales</h1>
  <p class="sub">Order by the truckload · Approve · Load · Invoice · Get paid</p>
  <div class="chips">
    <span class="chip"><b>01</b>Distributor portal</span>
    <span class="chip"><b>02</b>Sales manager &amp; officers</span>
    <span class="chip"><b>03</b>Finance &amp; credit control</span>
  </div>
</div>
<div class="foot"><i></i>ONE CONNECTED SYSTEM, FROM ORDER TO LEDGER<i></i></div>
</body></html>`;

const work = mkdtempSync(join(tmpdir(), "gc-share-"));
writeFileSync(join(work, "share.html"), html);
const browser = await chromium.launch({ channel: process.env.PW_CHANNEL ?? "chrome" });
const page = await browser.newPage({ viewport: { width: 1200, height: 630 }, deviceScaleFactor: 1 });
await page.goto(`file://${join(work, "share.html")}`, { waitUntil: "load" });
await page.evaluate(() => document.fonts.ready);
const png = join(process.argv[2] ?? work, "golden-cement-preview.png");
await page.screenshot({ path: png, type: "png" });
await browser.close();

// JPEG keeps it well under WhatsApp's ~300 KB preview limit.
const out = join(WEB, "public/share/golden-cement-preview.jpg");
execFileSync("sips", ["-s", "format", "jpeg", "-s", "formatOptions", "84", png, "--out", out], { stdio: "ignore" });
console.log(`Wrote ${out} (${Math.round(statSync(out).size / 1024)} KB, 1200x630)`);
