import { chromium } from "@playwright/test";
const [url, name, w, h] = process.argv.slice(2);
const b = await chromium.launch({ channel: "chrome", args: ["--disable-gpu", "--disable-extensions"] });
const ctx = await b.newContext({ viewport: { width: +w, height: +h }, deviceScaleFactor: 1, isMobile: true, hasTouch: true,
  userAgent: "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1" });
const page = await ctx.newPage();
await page.goto(url, { waitUntil: "load", timeout: 60000 }); await page.waitForTimeout(3000);
await page.screenshot({ path: `${process.env.OUT}/${name}.png`, fullPage: true });
const info = await page.evaluate(() => { const f = document.querySelector("iframe"); const r = f?.getBoundingClientRect(); return { vw: innerWidth, scrollW: document.documentElement.scrollWidth, scrollH: document.documentElement.scrollHeight, frame: r ? [Math.round(r.x), Math.round(r.y), Math.round(r.width), Math.round(r.height)] : null }; });
console.log(name, JSON.stringify(info));
await b.close();
