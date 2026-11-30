import { expect, test } from '@playwright/test';
import { financePath } from '../src/lib/paths';

test('the real Keycloak sign-in is a gold brand panel beside a plain form', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.goto(financePath('/api/auth/login'));
    await expect(page.getByRole('heading', { name: 'Welcome back' })).toBeVisible();
    await expect(page.getByPlaceholder('Username or email')).toBeVisible();
    await expect(page.getByPlaceholder('Password')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Show password' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Sign in', exact: true })).toBeVisible();
    await expect(page.locator('.pms-panel')).toBeVisible();
    await expect(page.locator('.pms-panel-title')).toHaveText('Golden Cement');
    await expect(page.locator('iframe')).toHaveCount(0);
});

test('the sign-in fits desktop windows without scrolling', async ({ page }) => {
    await page.goto(financePath('/api/auth/login'));
    for (const size of [
        { width: 1440, height: 900 },
        { width: 1366, height: 768 },
        { width: 1280, height: 720 },
        { width: 1000, height: 700 },
    ]) {
        await page.setViewportSize(size);
        expect(await page.evaluate(() => document.documentElement.scrollHeight <= innerHeight + 1), `${size.width}×${size.height}: height`).toBe(true);
        expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1), `${size.width}×${size.height}: width`).toBe(true);
        await expect(page.locator('#kc-login')).toBeInViewport();
    }
});

test('phones get the form alone, without the brand panel', async ({ browser }) => {
    for (const viewport of [
        { width: 999, height: 800 },
        { width: 390, height: 844 },
    ]) {
        const context = await browser.newContext({ viewport });
        const page = await context.newPage();
        await page.goto(financePath('/api/auth/login'));
        await expect(page.locator('#username')).toBeVisible();
        await expect(page.locator('.pms-panel')).toBeHidden();
        await expect(page.locator('#kc-login')).toBeInViewport();
        expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
        await context.close();
    }
});

test('signed-out and welcome are the same simple split page, with a Sign in button', async ({ page }) => {
    for (const [path, heading] of [['/signed-out', "You're signed out"], ['/welcome', 'Golden Cement']] as const) {
        await page.setViewportSize({ width: 1440, height: 900 });
        await page.goto(financePath(path));
        await expect(page.getByRole('heading', { name: heading, exact: true })).toBeVisible();
        await expect(page.locator('.auth-brand')).toBeVisible();
        await expect(page.locator('iframe')).toHaveCount(0);
        await expect(page.getByRole('link', { name: 'Sign in', exact: true })).toHaveAttribute('href', financePath('/api/auth/login'));
        await page.setViewportSize({ width: 390, height: 844 });
        await expect(page.locator('.auth-brand')).toBeHidden();
        await expect(page.getByRole('link', { name: 'Sign in', exact: true })).toBeInViewport();
        expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    }
});
