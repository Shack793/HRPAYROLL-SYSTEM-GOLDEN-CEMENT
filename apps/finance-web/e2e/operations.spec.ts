import { expect, test } from '@playwright/test';
import { financePath } from '../src/lib/paths';

test('operations scene supports stage exploration, playback and speed', async ({ page }) => {
    await page.goto(financePath('/operations/index.html'));
    await page.getByRole('button', { name: 'Pause operations simulation' }).click();
    await page.getByRole('button', { name: 'Explore Invoice', exact: true }).click();
    await expect(page.locator('#scene')).toHaveAttribute('data-stage', '3');
    await expect(page.locator('#metric')).toHaveText('54,400');
    await expect(page.locator('#unit')).toHaveText('GH₵ invoiced');
    await page.getByRole('button', { name: 'Explore Reconciled', exact: true }).click();
    await expect(page.locator('#metric')).toHaveText('0');
    await expect(page.locator('#unit')).toHaveText('GH₵ outstanding');
    await page.getByRole('button', { name: '1.5× truck speed' }).click();
    await expect(page.getByRole('button', { name: '2× truck speed' })).toBeVisible();
    await page.getByRole('button', { name: 'Explore Weighbridge', exact: true }).click();
    await page.getByRole('button', { name: 'Play operations simulation' }).click();
    await expect(page.locator('#scene')).toHaveAttribute('data-stage', '2', { timeout: 8000 });
});

test('reduced motion starts paused and the scene fits a phone', async ({ page }) => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto(financePath('/operations/index.html'));
    await expect(page.getByRole('button', { name: 'Play operations simulation' })).toBeVisible();
    await page.getByRole('button', { name: 'Explore Payment', exact: true }).click();
    await expect(page.locator('#metric')).toHaveText('54,400');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.goto(financePath('/signed-out'));
    await expect(page.frameLocator('.auth-simulation').getByRole('heading', { name: 'A plant in motion. Finance in flow.' })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

test('background mode shows only the animated factory scene', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    const response = await page.goto(financePath('/operations/index.html?background=1'));
    expect(response?.headers()['content-security-policy']).toContain("frame-ancestors 'self'");
    expect(response?.headers()['x-frame-options']).not.toBe('DENY');
    await expect(page.locator('html')).toHaveClass(/background-mode/);
    await expect(page.locator('#scene > svg')).toBeVisible();
    await expect(page.locator('.intro')).toBeHidden();
    await expect(page.locator('.controls')).toBeHidden();
    await expect(page.locator('.timeline')).toBeHidden();
    await expect(page.locator('.photo-status')).toBeHidden();
    await expect(page.locator('.document')).toBeHidden();
    await expect(page.locator('.traffic-vehicle')).toHaveCount(3);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    expect(await page.evaluate(() => document.documentElement.scrollHeight <= innerHeight)).toBe(true);
});

test('the real Keycloak sign-in includes the interactive scene', async ({ page }) => {
    await page.goto(financePath('/api/auth/login'));
    await expect(page.locator('#username')).toBeVisible();
    await expect(page.locator('#password')).toBeVisible();
    const scene = page.frameLocator('.operations-frame');
    await expect(scene.getByRole('heading', { name: 'A plant in motion. Finance in flow.' })).toBeVisible();
    await scene.getByRole('button', { name: 'Pause operations simulation' }).click();
    await scene.getByRole('button', { name: 'Explore Invoice', exact: true }).click();
    await expect(scene.locator('#metric')).toHaveText('54,400');
    await page.screenshot({ path: '/private/tmp/finance-reference-desktop.png', fullPage: true });
    await page.setViewportSize({ width: 390, height: 844 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await expect(page.locator('#kc-login')).toBeInViewport();
    await page.screenshot({ path: '/private/tmp/finance-reference-phone.png', fullPage: true });
});

test('traffic moves forward continuously, recycles offscreen and ignores stage seeking', async ({ page }) => {
    await page.clock.install();
    await page.goto(financePath('/operations/index.html'));
    const readTraffic = () =>
        page.locator('.traffic-vehicle').evaluateAll((vehicles) =>
            vehicles.map((vehicle) => ({
                x: (vehicle as SVGGraphicsElement).transform.baseVal.getItem(0).matrix.e,
                journey: vehicle.getAttribute('data-journey'),
                kind: vehicle.getAttribute('data-kind'),
            })),
        );
    let previous = await readTraffic();
    expect(new Set(previous.map((vehicle) => vehicle.kind)).size).toBe(3);
    let recycled = false;
    for (let i = 0; i < 120; i++) {
        await page.clock.runFor(300);
        const current = await readTraffic();
        current.forEach((vehicle, index) => {
            if (vehicle.journey === previous[index].journey) {
                expect(vehicle.x).toBeGreaterThan(previous[index].x);
            } else {
                expect(previous[index].x).toBeGreaterThan(800);
                expect(vehicle.x).toBeLessThan(-350);
                recycled = true;
            }
        });
        previous = current;
    }
    expect(recycled).toBe(true);
    await page.getByRole('button', { name: 'Pause operations simulation' }).click();
    const paused = await readTraffic();
    await page.getByRole('button', { name: 'Explore Loading', exact: true }).click();
    await page.clock.runFor(1000);
    expect(await readTraffic()).toEqual(paused);
    await page.getByRole('button', { name: 'Explore Reconciled', exact: true }).click();
    expect(await readTraffic()).toEqual(paused);
    await page.getByRole('button', { name: 'Play operations simulation' }).click();
    await page.clock.runFor(500);
    const resumed = await readTraffic();
    resumed.forEach((vehicle, index) => expect(vehicle.x).toBeGreaterThan(paused[index].x));
});

test('login illustration fits desktop windows without a branding strip or scrolling', async ({ page }) => {
    await page.goto(financePath('/api/auth/login'));
    const frame = page.frameLocator('.operations-frame');
    await expect(frame.locator('#scene > svg')).toBeVisible();
    await frame.getByRole('button', { name: 'Pause operations simulation' }).click();
    await expect(frame.locator('header')).toHaveCount(0);
    for (const size of [
        { width: 1440, height: 900 },
        { width: 1366, height: 768 },
        { width: 1280, height: 720 },
        { width: 1100, height: 640 },
    ]) {
        await page.setViewportSize(size);
        await frame.getByRole('button', { name: 'Explore Invoice', exact: true }).click();
        const fits = await frame.locator('html').evaluate((element) => ({
            height: element.scrollHeight <= innerHeight + 1,
            width: element.scrollWidth <= innerWidth + 1,
        }));
        expect(fits, `${size.width}×${size.height}: illustration`).toEqual({ height: true, width: true });
        expect(await page.evaluate(() => document.documentElement.scrollHeight <= innerHeight + 1), `${size.width}×${size.height}: login`).toBe(true);
        await expect(frame.locator('footer')).toBeInViewport();
        await expect(page.locator('#kc-login')).toBeInViewport();
        if (size.width === 1366) await page.screenshot({ path: '/private/tmp/login-scene-no-scroll.png' });
    }
});

test('tablets and phones get a light brand band instead of the scene', async ({ browser }) => {
    for (const viewport of [
        { width: 1024, height: 768 },
        { width: 390, height: 844 },
    ]) {
        const context = await browser.newContext({ viewport });
        const page = await context.newPage();
        await page.goto(financePath('/api/auth/login'));
        await expect(page.locator('#username')).toBeVisible();
        await expect(page.locator('.pms-band')).toBeVisible();
        await page.waitForTimeout(500);
        await expect(page.locator('.operations-frame'), `${viewport.width}px: the scene is never loaded`).toHaveCount(0);
        await expect(page.locator('#kc-login')).toBeInViewport();
        expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
        await context.close();
    }
});

test('helmeted staff walk behind traffic and stop with playback', async ({ page }) => {
    await page.clock.install();
    await page.goto(financePath('/operations/index.html'));
    await expect(page.locator('.plant-worker')).toHaveCount(3);
    const poses = () =>
        page.locator('.plant-worker').evaluateAll((workers) =>
            workers.map((worker) => ({
                transform: worker.getAttribute('transform'),
                frame: worker.querySelector('svg')!.getAttribute('viewBox'),
            })),
        );
    const initial = await poses();
    await page.clock.runFor(1500);
    const walking = await poses();
    expect(walking).not.toEqual(initial);
    await page.getByRole('button', { name: 'Pause operations simulation' }).click();
    const paused = await poses();
    await page.clock.runFor(1000);
    expect(await poses()).toEqual(paused);
    await page.screenshot({ path: '/private/tmp/cement-workers-scene.png' });
});

test('empty pickup trucks use the opposite lane and only recycle offscreen', async ({ page }) => {
    await page.clock.install();
    await page.goto(financePath('/operations/index.html'));
    const read = () =>
        page.locator('.inbound-vehicle').evaluateAll((vehicles) =>
            vehicles.map((vehicle) => ({
                x: (vehicle as SVGGraphicsElement).transform.baseVal.getItem(0).matrix.e,
                journey: vehicle.getAttribute('data-journey'),
                kind: vehicle.getAttribute('data-kind'),
            })),
        );
    await expect(page.locator('.inbound-vehicle')).toHaveCount(3);
    let previous = await read();
    expect(previous.every((vehicle) => vehicle.kind?.startsWith('Empty '))).toBe(true);
    let recycled = false;
    for (let i = 0; i < 130; i++) {
        await page.clock.runFor(300);
        const current = await read();
        current.forEach((vehicle, index) => {
            if (vehicle.journey === previous[index].journey) expect(vehicle.x).toBeLessThan(previous[index].x);
            else {
                expect(previous[index].x).toBeLessThan(-260);
                expect(vehicle.x).toBeGreaterThan(1200);
                recycled = true;
            }
        });
        previous = current;
    }
    expect(recycled).toBe(true);
    await page.getByRole('button', { name: 'Pause operations simulation' }).click();
    const paused = await read();
    await page.getByRole('button', { name: 'Explore Loading', exact: true }).click();
    await page.clock.runFor(1000);
    expect(await read()).toEqual(paused);
});

test('walking uses all eight gait phases at a distance-matched cadence', async ({ page }) => {
    await page.clock.install();
    await page.goto(financePath('/operations/index.html'));
    const phases = new Set<string>();
    for (let i = 0; i < 32; i++) {
        await page.clock.runFor(100);
        phases.add((await page.locator('.plant-worker').first().getAttribute('data-gait-frame'))!);
    }
    expect(phases.size).toBe(8);
    await page.getByRole('button', { name: 'Pause operations simulation' }).click();
    await page.screenshot({ path: '/private/tmp/cement-two-lanes-walking.png' });
});

test('both lanes share the same mixed fleet before and after loading', async ({ page }) => {
    await page.clock.install();
    await page.goto(financePath('/operations/index.html'));
    for (let cycle = 0; cycle < 3; cycle++) {
        const outgoing = await page
            .locator('.traffic-vehicle')
            .evaluateAll((vehicles) => vehicles.map((vehicle) => vehicle.getAttribute('data-color')).sort());
        const incoming = await page
            .locator('.inbound-vehicle')
            .evaluateAll((vehicles) => vehicles.map((vehicle) => vehicle.getAttribute('data-color')).sort());
        expect(outgoing).toEqual(['Burgundy', 'Forest green', 'Royal blue']);
        expect(incoming).toEqual(outgoing);
        await page.clock.runFor(30000);
    }
    await page.getByRole('button', { name: 'Pause operations simulation' }).click();
    await page.screenshot({ path: '/private/tmp/cement-matched-fleet.png' });
});

test('bulk deliveries share the fleet and the marshal signals with planted feet', async ({ page }) => {
    await page.clock.install();
    await page.goto(financePath('/operations/index.html'));
    await expect(page.locator('.traffic-vehicle[data-kind^="Bulk cement tanker"]')).toHaveCount(1);
    await expect(page.locator('.traffic-vehicle[data-kind^="Bagged cement"]')).toHaveCount(2);
    await expect(page.locator('.inbound-vehicle[data-kind^="Empty bulk tanker"]')).toHaveCount(1);
    const marshal = page.locator('.traffic-marshal');
    const position = await marshal.getAttribute('transform');
    const frames = new Set<string>();
    for (let i = 0; i < 32; i++) {
        await page.clock.runFor(75);
        frames.add((await marshal.getAttribute('data-signal-frame'))!);
        expect(await marshal.getAttribute('transform')).toBe(position);
    }
    expect(frames.size).toBe(8);
    await page.getByRole('button', { name: 'Pause operations simulation' }).click();
    const paused = await marshal.getAttribute('data-signal-frame');
    await page.clock.runFor(1000);
    expect(await marshal.getAttribute('data-signal-frame')).toBe(paused);
    await page.screenshot({ path: '/private/tmp/cement-marshal-bulk.png' });
});

test('truck speed changes leave staff at their natural walking pace', async ({ page }) => {
    await page.clock.install();
    await page.goto(financePath('/operations/index.html'));
    const read = () =>
        page.evaluate(() => ({
            worker: (document.querySelector('.plant-worker') as SVGGraphicsElement).transform.baseVal.getItem(0).matrix.e,
            truck: (document.querySelector('.traffic-vehicle') as SVGGraphicsElement).transform.baseVal.getItem(0).matrix.e,
            marshal: document.querySelector('.traffic-marshal')!.getAttribute('data-signal-frame'),
        }));
    for (const speed of [1.5, 2, 1.5]) {
        await expect(page.locator('#speed')).toHaveText(`${speed}× truck speed`);
        const before = await read();
        await page.clock.runFor(1000);
        const after = await read();
        expect(after.worker - before.worker).toBeCloseTo(18, 0);
        expect((after.truck - before.truck) / (after.worker - before.worker)).toBeCloseTo((60 * speed) / 18, 1);
        await page.locator('#speed').click();
    }
    await page.getByRole('button', { name: 'Pause operations simulation' }).click();
    const paused = await read();
    await page.clock.runFor(1000);
    expect(await read()).toEqual(paused);
});

test('exit supervisor observes passing trucks and records their numbers', async ({ page }) => {
    await page.clock.install();
    await page.goto(financePath('/operations/index.html'));
    await expect(page.locator('.traffic-marshal')).toHaveAttribute('data-facing', 'approaching-traffic-left');
    await expect(page.locator('.marshal-sprite image')).toHaveAttribute('href', 'assets/marshal-beckon-v2.webp');
    const supervisor = page.locator('.dispatch-supervisor');
    const position = await supervisor.getAttribute('transform');
    const frames = new Set<string>();
    for (let i = 0; i < 100; i++) {
        await page.clock.runFor(150);
        frames.add((await supervisor.getAttribute('data-log-frame'))!);
        expect(await supervisor.getAttribute('transform')).toBe(position);
    }
    expect(frames.size).toBe(4);
    expect(await supervisor.getAttribute('data-recording-truck')).toBeTruthy();
    await page.getByRole('button', { name: 'Pause operations simulation' }).click();
    const paused = await supervisor.getAttribute('data-log-frame');
    await page.clock.runFor(1000);
    expect(await supervisor.getAttribute('data-log-frame')).toBe(paused);
    await page.screenshot({ path: '/private/tmp/cement-exit-supervisor.png' });
});
