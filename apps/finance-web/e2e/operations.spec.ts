import { expect, test } from '@playwright/test';

test('the real Keycloak sign-in is a gold brand panel beside a plain form', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.goto('/api/auth/login');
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
    await page.goto('/api/auth/login');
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
        await page.goto('/api/auth/login');
        await expect(page.locator('#username')).toBeVisible();
        await expect(page.locator('.pms-panel')).toBeHidden();
        await expect(page.locator('#kc-login')).toBeInViewport();
        expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
        await context.close();
    }
});

test('unavailable and welcome are the same split page, with the plant scene beside them', async ({ page }) => {
    for (const [path, heading, cta, href] of [
        ['/unavailable?reason=auth', 'Sign-in is temporarily unavailable', 'Try signing in again', '/api/auth/login?returnTo=%2F'],
        ['/', 'Golden Cement SmartProSys', 'Sign in', '/api/auth/login'],
    ] as const) {
        await page.setViewportSize({ width: 1440, height: 900 });
        await page.goto(path);
        await expect(page.getByRole('heading', { name: heading, exact: true })).toBeVisible();
        await expect(page.locator('.auth-brand')).toBeVisible();
        await expect(page.locator('.auth-slogan')).toHaveText('The eye of the eagle');
        await expect(page.frameLocator('iframe[title="Golden Cement factory operations illustration"]').getByRole('heading', { name: 'Factory operations' })).toBeVisible();
        expect(await page.evaluate(() => document.documentElement.scrollHeight)).toBe(900);
        await expect(page.getByRole('link', { name: cta, exact: true })).toHaveAttribute('href', href);
        await page.setViewportSize({ width: 390, height: 844 });
        await expect(page.locator('.auth-brand')).toBeHidden();
        await expect(page.locator('iframe')).toBeHidden();
        await expect(page.locator('.auth-slogan')).toHaveText('The eye of the eagle');
        await expect(page.getByRole('link', { name: cta, exact: true })).toBeInViewport();
        expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    }
});

test('the plant scene starts with the page on wide screens, fades in whole, and phones never download it', async ({ browser }) => {
    for (const path of ['/', '/register']) {
        const phone = await browser.newContext({ viewport: { width: 390, height: 844 } });
        const page = await phone.newPage();
        const scene: string[] = [];
        page.on('request', (request) => { if (request.url().includes('/plant-scene/')) scene.push(request.url()); });
        await page.goto(path, { waitUntil: 'load' });
        await page.waitForTimeout(1500);
        expect(scene, `${path} on a phone`).toEqual([]);
        await phone.close();
    }
    const wide = await browser.newContext({ viewport: { width: 1440, height: 900 } });
    const page = await wide.newPage();
    const response = await page.request.get('/');
    expect(await response.text()).toContain('/plant-scene/index.html?v=');
    await page.goto('/');
    const frame = page.frameLocator('iframe[title="Golden Cement factory operations illustration"]');
    await expect(frame.locator('html.ready')).toHaveCount(1);
    await expect(frame.locator('main.simulation')).toHaveCSS('opacity', '1');
    const cached = await page.request.get('/plant-scene/scene.js?v=check');
    expect(cached.headers()['cache-control']).toContain('max-age=604800');
    await wide.close();
});

test('registration shows the plant scene beside the form, which scrolls on its own', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.goto('/register');
    await expect(page.getByRole('heading', { name: 'Register as a distributor' })).toBeVisible();
    const scene = page.frameLocator('iframe[title="Golden Cement factory operations illustration"]');
    await expect(scene.getByRole('heading', { name: 'Factory operations' })).toBeVisible();
    await expect(scene.getByRole('navigation', { name: 'Operations stages' })).toBeVisible();
    await expect(scene.locator('html.ready')).toHaveCount(1);
    // The page is exactly the window: only the form panel scrolls, so nothing shows below the scene.
    expect(await page.evaluate(() => document.documentElement.scrollHeight)).toBe(900);
    await page.getByRole('button', { name: 'Send registration' }).scrollIntoViewIfNeeded();
    expect(await page.evaluate(() => scrollY)).toBe(0);

    await page.setViewportSize({ width: 390, height: 844 });
    await expect(page.locator('iframe')).toBeHidden();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
