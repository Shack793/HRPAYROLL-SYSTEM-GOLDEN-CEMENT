import { chromium } from "@playwright/test";
const [url, name, w, h, mobile] = process.argv.slice(2);
const b = await chromium.launch({ channel: "chrome", args: ["--disable-gpu"] });
const ctx = await b.newContext({ viewport: { width: +w, height: +h }, deviceScaleFactor: 1, isMobile: mobile === "1", hasTouch: mobile === "1" });
const page = await ctx.newPage();
await page.goto(url, { waitUntil: "load", timeout: 60000 }); await page.waitForTimeout(3500);
const f = page.locator("iframe").first();
if (await f.count()) { await f.scrollIntoViewIfNeeded(); await page.waitForTimeout(1500); }
await page.screenshot({ path: `${process.env.OUT}/${name}.png` });
const info = await page.evaluate(() => { const f = document.querySelector("iframe"); const r = f?.getBoundingClientRect(); return { frame: r ? [Math.round(r.width), Math.round(r.height)] : null }; });
console.log(name, JSON.stringify(info));
await b.close();
