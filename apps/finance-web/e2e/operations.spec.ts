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
    await expect(page.locator('.pms-panel-title')).toHaveText('Golden Cement SmartProSys');
    await expect(page.locator('.pms-panel-slogan')).toHaveText('The eye of the eagle');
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

test('unavailable and welcome are the same split page as the sign-in, with the gold brand panel beside them', async ({ page }) => {
    for (const [path, heading, cta, href] of [
        ['/unavailable?reason=auth', 'Sign-in is temporarily unavailable', 'Try signing in again', '/api/auth/login?returnTo=%2F'],
        ['/welcome', 'Golden Cement SmartProSys', 'Sign in', '/api/auth/login'],
    ] as const) {
        await page.setViewportSize({ width: 1440, height: 900 });
        await page.goto(financePath(path));
        await expect(page.getByRole('heading', { name: heading, exact: true })).toBeVisible();
        await expect(page.locator('.auth-brand')).toBeVisible();
        await expect(page.locator('.auth-brand-title')).toHaveText('Golden Cement SmartProSys');
        await expect(page.locator('.auth-brand-slogan')).toHaveText('The eye of the eagle');
        await expect(page.locator('iframe')).toHaveCount(0);
        expect(await page.evaluate(() => document.documentElement.scrollHeight)).toBe(900);
        await expect(page.getByRole('link', { name: cta, exact: true })).toHaveAttribute('href', financePath(href));
        await page.setViewportSize({ width: 390, height: 844 });
        await expect(page.locator('.auth-brand')).toBeHidden();
        await expect(page.locator('.auth-slogan')).toHaveText('The eye of the eagle');
        await expect(page.getByRole('link', { name: cta, exact: true })).toBeInViewport();
        expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    }
});

test('registration shows the gold brand panel beside the form, which scrolls on its own', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.goto(financePath('/register'));
    await expect(page.getByRole('heading', { name: 'Register as a distributor' })).toBeVisible();
    await expect(page.locator('.auth-brand-slogan')).toHaveText('The eye of the eagle');
    await expect(page.locator('iframe')).toHaveCount(0);
    // The page is exactly the window: only the form panel scrolls, so nothing shows below the panel.
    expect(await page.evaluate(() => document.documentElement.scrollHeight)).toBe(900);
    await page.getByRole('button', { name: 'Send registration' }).scrollIntoViewIfNeeded();
    expect(await page.evaluate(() => scrollY)).toBe(0);

    await page.setViewportSize({ width: 390, height: 844 });
    await expect(page.locator('.auth-brand')).toBeHidden();
    await expect(page.locator('.auth-slogan')).toHaveText('The eye of the eagle');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
