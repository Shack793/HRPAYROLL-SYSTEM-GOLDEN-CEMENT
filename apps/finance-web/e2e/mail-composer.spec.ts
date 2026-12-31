import { expect, test } from "@playwright/test";

async function openComposer(page: import("@playwright/test").Page) {
  await page.goto("/api/auth/login?returnTo=/webmail");
  await page.locator("#username").fill("manager");
  await page
    .locator("#password")
    .fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await expect(
    page.getByRole("heading", { name: "My MailBox", exact: true }),
  ).toBeVisible();
  // The button can render before the page is ready to respond, so retry until the window opens.
  await expect(async () => {
    await page
      .getByRole("button", { name: "New message", exact: true })
      .first()
      .click();
    await expect(page.getByRole("dialog")).toBeVisible({ timeout: 2000 });
  }).toPass();
  return page.getByRole("dialog");
}

async function removeFixture(
  page: import("@playwright/test").Page,
  id: string,
) {
  const root = `/api/bff/api/v1/mail/messages/${id}`;
  await page.request.patch(root, {
    headers: { "x-pms-csrf": "1" },
    data: { folder: "TRASH" },
  });
  await page.request.delete(root, { headers: { "x-pms-csrf": "1" } });
}

test("recipient chips, templates, preview and autosave retain the latest edit across a slow save", async ({
  page,
}) => {
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  const composer = await openComposer(page);
  await expect(composer.getByLabel("Cc", { exact: true })).toHaveCount(0);
  await composer.getByLabel("To", { exact: true }).fill("employee");
  await composer
    .getByRole("option")
    .filter({ hasText: /employee\./ })
    .first()
    .click();
  await expect(
    composer.getByRole("button", { name: /^Remove recipient employee\./ }),
  ).toBeVisible();
  await composer.getByRole("button", { name: "Cc", exact: true }).click();
  await composer.getByLabel("Cc", { exact: true }).fill("incomplete-address");
  await composer.getByLabel("Subject", { exact: true }).focus();
  await expect(composer.getByLabel("Cc", { exact: true })).toHaveAttribute(
    "aria-invalid",
    "true",
  );
  await composer
    .getByRole("button", { name: "Remove recipient incomplete-address" })
    .click();
  await composer.getByRole("button", { name: "Bcc", exact: true }).click();
  await composer.getByLabel("Bcc", { exact: true }).fill("private@example.org");
  await composer.getByLabel("Bcc", { exact: true }).press("Enter");
  await composer.getByRole("button", { name: "Templates" }).click();
  await page
    .getByRole("button", { name: /Dispatch update Keep a delivery moving/ })
    .click();
  await expect(composer.getByLabel("Subject", { exact: true })).toHaveValue(
    "Dispatch update",
  );
  await expect(composer.getByLabel("Message body")).toHaveValue(
    /Order reference:/,
  );
  const subject = `Composer upgrade ${Date.now()}`;
  await composer.getByLabel("Subject", { exact: true }).fill(subject);
  await expect(composer.getByRole("status")).toHaveText("Draft saved");
  const query = `/api/bff/api/v1/mail/messages?folder=DRAFTS&q=${encodeURIComponent(subject)}`;
  let rows = await (await page.request.get(query)).json();
  expect(rows).toHaveLength(1);
  const id = rows[0].id as string;
  let signalStarted!: () => void;
  let release!: () => void;
  const started = new Promise<void>((resolve) => {
    signalStarted = resolve;
  });
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  let delayed = false;
  await page.route(`**/api/bff/api/v1/mail/drafts/${id}`, async (route) => {
    if (!delayed && route.request().method() === "PUT") {
      delayed = true;
      const response = await route.fetch();
      signalStarted();
      await gate;
      await route.fulfill({ response });
    } else await route.continue();
  });
  await composer
    .getByLabel("Message body")
    .fill("First revision while the server is slow.");
  await started;
  const latest =
    "Hello team,\n\nPlease confirm the dispatch details below.\n\n• Order reference: GC-2048\n• Product and quantity: 200 bags\n• Expected arrival: 10:00 am, Accra\n\nThank you,\nGolden Cement Ghana Ltd.";
  await composer.getByLabel("Message body").fill(latest);
  release();
  await expect
    .poll(async () => {
      rows = await (await page.request.get(query)).json();
      return rows[0]?.body;
    })
    .toBe(latest);
  await expect(composer.getByRole("status")).toHaveText("Draft saved");
  expect(rows).toHaveLength(1);
  await composer.getByRole("button", { name: "Preview message" }).click();
  await expect(
    composer.getByRole("region", { name: "Message preview" }),
  ).toContainText("Visible only to you");
  await composer.getByRole("button", { name: "Back to writing" }).click();
  await expect(composer.getByLabel("Message body")).toHaveValue(latest);
  await composer.getByRole("button", { name: "Expand composer" }).click();
  await expect
    .poll(async () => (await composer.boundingBox())!.width)
    .toBeGreaterThan(1000);
  await composer.getByRole("button", { name: "Exit expanded view" }).click();
  for (const theme of ["light", "dark"]) {
    await page.evaluate((theme) => {
      document.documentElement.classList.remove("light", "dark");
      document.documentElement.classList.add(theme);
    }, theme);
    for (const width of [1440, 390, 320]) {
      await page.setViewportSize({ width, height: 900 });
      await expect(
        composer.getByRole("button", { name: "Save draft", exact: true }),
      ).toBeInViewport();
      expect(
        await composer.evaluate(
          (element) => element.scrollWidth <= element.clientWidth + 1,
        ),
      ).toBe(true);
      expect(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= innerWidth,
        ),
      ).toBe(true);
      await page.screenshot({
        path: `/tmp/golden-cement-composer-${theme}-${width}.png`,
        animations: "disabled",
      });
    }
  }
  await composer.getByLabel("Message body").press("Control+s");
  await expect(composer.getByRole("status")).toHaveText("Draft saved");
  await composer.getByRole("button", { name: "Close composer" }).click();
  await expect(composer).toHaveCount(0);
  await removeFixture(page, id);
  expect(errors).toEqual([]);
});

test("failed attachments can be retried and invalid files are rejected before uploading", async ({
  page,
}) => {
  const composer = await openComposer(page);
  const subject = `Composer attachment ${Date.now()}`;
  await composer.getByLabel("Subject", { exact: true }).fill(subject);
  let failOnce = true;
  await page.route(
    "**/api/bff/api/v1/mail/drafts/*/attachments",
    async (route) => {
      if (failOnce) {
        failOnce = false;
        await route.fulfill({
          status: 503,
          contentType: "application/problem+json",
          body: JSON.stringify({
            title: "Temporarily unavailable",
            detail: "Try uploading again.",
          }),
        });
      } else await route.continue();
    },
  );
  await composer.getByLabel("Attach files", { exact: true }).setInputFiles({
    name: "dispatch.txt",
    mimeType: "text/plain",
    buffer: Buffer.from("Ghana dispatch"),
  });
  await expect(
    composer.getByText("Upload failed", { exact: false }),
  ).toBeVisible();
  await composer.getByRole("button", { name: "Retry dispatch.txt" }).click();
  await expect(composer.getByText("Ready", { exact: false })).toBeVisible();
  await expect(
    composer.getByRole("button", { name: "Remove dispatch.txt" }),
  ).toBeVisible();
  await composer.getByLabel("Attach files", { exact: true }).setInputFiles({
    name: "empty.txt",
    mimeType: "text/plain",
    buffer: Buffer.alloc(0),
  });
  await expect(composer.getByRole("alert")).toContainText(
    "Empty files cannot be attached",
  );
  await composer.getByRole("button", { name: "Dismiss error" }).click();
  await composer.getByRole("button", { name: "Remove dispatch.txt" }).click();
  await expect(
    composer.getByRole("button", { name: "Remove dispatch.txt" }),
  ).toHaveCount(0);
  await composer.getByRole("button", { name: "Discard draft" }).click();
  await composer
    .getByRole("alert")
    .getByRole("button", { name: "Discard draft", exact: true })
    .click();
  await expect(composer).toHaveCount(0);
  const rows = await (
    await page.request.get(
      `/api/bff/api/v1/mail/messages?folder=TRASH&q=${encodeURIComponent(subject)}`,
    )
  ).json();
  expect(rows).toHaveLength(1);
  await removeFixture(page, rows[0].id);
});
