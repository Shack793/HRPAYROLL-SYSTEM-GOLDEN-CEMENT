# Report for Mr. Collins

The five-page PDF and standalone HTML cover six delivered changes: the 800–1,000 bag loading range, direct quantity entry and truck counts, Golden Cement bag artwork, 30t/50t bulk capacities, standard sales-assisted registration, and distributor lookup with manager approval.

The HTML embeds its images, works offline, adapts to mobile screens, and includes an illustrative loading calculator. The PDF preserves clickable section links and tagged text.

Rebuild from the repository root:

```sh
python3 scripts/build-collins-report.py
node scripts/render-collins-report.cjs
```

Rendering requires the workspace's Playwright dependency and Google Chrome. Set `PW_CHANNEL=chromium` to use a previously installed Playwright Chromium instead. The renderer checks five print pages, footer clearance, widths of 320/390/768/1440px, and valid/invalid loading examples. The screenshot inputs are current order cards captured on 23 December 2026.
