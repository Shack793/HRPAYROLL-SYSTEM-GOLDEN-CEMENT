#!/usr/bin/env node
/** Render the standalone report to a tagged A4 PDF and verify print/mobile layout. */
const { chromium } = require('@playwright/test');
const { pathToFileURL } = require('node:url');
const path = require('node:path');
const fs = require('node:fs');

(async () => {
  const browser = await chromium.launch({ channel: process.env.PW_CHANNEL ?? 'chrome' });
  try {
    const page = await browser.newPage({ viewport: { width: 1100, height: 1200 } });
    const directory = path.resolve(__dirname, '../output/reports/collins');
    const basename = 'Golden-Cement-Report-for-Mr-Collins';
    await page.goto(pathToFileURL(path.join(directory, `${basename}.html`)).href);
    await page.evaluate(() => Promise.all([...document.images].map(image => image.decode())));
    await page.emulateMedia({ media: 'print' });
    const layout = await page.locator('.page').evaluateAll(pages => pages.map(section => {
      const top = section.getBoundingClientRect().top;
      const footer = section.querySelector('.footer');
      return {
        section: section.id,
        contentBottom: footer.previousElementSibling.getBoundingClientRect().bottom - top,
        footerTop: footer.getBoundingClientRect().top - top,
      };
    }));
    if (layout.length !== 5 || layout.some(item => item.contentBottom > item.footerTop - 12)) {
      throw new Error(`Print layout failed: ${JSON.stringify(layout)}`);
    }
    await page.pdf({ path: path.join(directory, `${basename}.pdf`), format: 'A4',
      printBackground: true, preferCSSPageSize: true, tagged: true, outline: true });
    await page.emulateMedia({ media: 'screen' });
    for (const width of [320, 390, 768, 1440]) {
      await page.setViewportSize({ width, height: 900 });
      if (!await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)) {
        throw new Error(`Horizontal overflow at ${width}px`);
      }
    }
    await page.locator('#bags').fill('1800');
    if (!(await page.locator('#plan').textContent()).includes('900 + 900')) throw new Error('Loading example failed');
    await page.locator('#bags').fill('1500');
    if (!(await page.locator('#plan').textContent()).includes('1,600')) throw new Error('Invalid-load guidance failed');
    if (fs.readFileSync(path.join(directory, `${basename}.html`), 'utf8').includes('IMPLEMENTED IN THE LOCAL DEVELOPMENT SYSTEM')) {
      throw new Error('Outdated status badge remains');
    }
    console.log('Rendered five-page PDF; print layout, four screen widths and loading examples passed.');
  } finally {
    await browser.close();
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
