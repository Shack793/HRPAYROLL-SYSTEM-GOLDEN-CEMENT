import {test,expect,type Page} from '@playwright/test';
async function prepare(page:Page,access='BUYER'){
 await page.route('**/api/bff/api/v1/portal/home',async r=>{const res=await r.fetch();const data=await res.json();await r.fulfill({json:{...data,access,teamMember:true}});});
 await page.route('**/api/bff/api/v1/portal/team/orders/dashboard',r=>r.fulfill({json:{access,name:'Ama Member',business:'Tema Test Depot',mine:{total:0,drafts:0,active:0,dispatched:0},recent:[],tasks:[]}}));
 await page.goto('/api/auth/login?retry=1&returnTo=/portal');
 await page.locator('#username').fill('portal');await page.locator('#password').fill(process.env.E2E_PASSWORD??'Cement@2026!');await page.locator('#kc-login').click();
 await page.waitForURL('**/portal/team/dashboard');
 await expect(page.getByRole('heading',{name:'Team dashboard'})).toBeVisible();
 await expect(page.locator('.overview-hero')).toContainText('Welcome, Ama');
}
test('team members land on their dashboard with buying tools and mobile navigation',async({page})=>{
 await prepare(page);
 await expect(page.getByRole('link',{name:/Place an order/}).first()).toBeVisible();
 await expect(page.getByRole('link',{name:/My drafts/})).toHaveAttribute('href','/portal/team/orders?creator=ME&status=DRAFT');
 await expect(page.getByRole('link',{name:/Team Orders See/})).toBeVisible();
 await page.setViewportSize({width:390,height:844});
 expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
 await page.screenshot({path:'test-results/team-dashboard-mobile.png',fullPage:true,animations:'disabled'});
});
test('viewer dashboard stays read-only and accounts members see payment tools',async({page})=>{
 await prepare(page,'VIEWER');
 await expect(page.getByRole('link',{name:/Place an order/})).toHaveCount(0);
 await expect(page.getByRole('link',{name:/Account documents/})).toBeVisible();
 await expect(page.getByRole('link',{name:/Browse team orders/})).toBeVisible();
});
test('accounts members get payment shortcuts without buying actions',async({page})=>{
 await prepare(page,'ACCOUNTS');
 await expect(page.getByRole('link',{name:/Payments & account/})).toBeVisible();
 await expect(page.getByRole('link',{name:/Place an order/})).toHaveCount(0);
 await expect(page.getByRole('heading',{name:'Payments needing attention'})).toBeVisible();
});
