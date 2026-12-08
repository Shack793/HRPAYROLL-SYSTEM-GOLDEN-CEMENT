import {expect,test,type Page} from '@playwright/test';
async function login(page:Page){
 await page.goto('/api/auth/login?retry=1&returnTo=/portal/team/orders');
 await page.locator('#username').fill('portal');await page.locator('#password').fill(process.env.E2E_PASSWORD??'Cement@2026!');await page.locator('#kc-login').click();
 await page.waitForURL('**/portal/team/orders');
}
const order={id:'team-order-test',orderNo:'SO-TEAM-101',customerId:'customer',createdBy:'buyer-1',createdName:'Ama Buyer',channel:'PORTAL',status:'SUBMITTED',collection:'PICKUP',requestedDate:'2026-12-09',scheduledDate:null,total:'54000',tonnes:'30',trucks:1};
async function mock(page:Page,access='OWNER'){
 await page.route('**/api/bff/api/v1/portal/home',async r=>{const response=await r.fetch();const data=await response.json();await r.fulfill({json:{...data,access}});});
 await page.route('**/api/bff/api/v1/portal/team',r=>r.fulfill({json:{access,me:'owner',mainOwner:true,seats:{used:1,limit:20},people:[],showPrices:false,pending:0}}));
 await page.route('**/api/bff/api/v1/portal/team/orders/overview',r=>r.fulfill({json:{total:1,active:1,attention:0,value:'54000',creators:[{id:'buyer-1',name:'Ama Buyer',orders:1}]}}));
 await page.route('**/api/bff/api/v1/portal/team/orders?*',r=>{const p=new URL(r.request().url()).searchParams;const match=(!p.get('q')||order.orderNo.includes(p.get('q')!))&&(!p.get('creator')||p.get('creator')==='buyer-1')&&(p.get('status')==='ALL'||p.get('status')===order.status);return r.fulfill({json:{items:match?[order]:[],page:0,size:12,total:match?1:0}});});
}
test('owners see their retailers\' orders, filter by retailer, switch layouts and return to Retailers',async({page})=>{
 await mock(page);await login(page);
 await expect(page.getByRole('heading',{name:'Retailer orders',exact:true})).toBeVisible();
 await expect(page.getByRole('article').getByText('Ama Buyer',{exact:true})).toBeVisible();
 await page.getByLabel('Filter by who placed it').selectOption('buyer-1');
 await page.getByLabel('Filter by order status').selectOption('SUBMITTED');
 await page.getByRole('button',{name:'List view'}).click();
 await expect(page.getByRole('button',{name:'Manage order',exact:true})).toBeVisible();
 await page.setViewportSize({width:390,height:844});
 expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
 await page.screenshot({path:'test-results/team-orders-mobile.png',fullPage:true,animations:'disabled'});
 await page.getByRole('textbox',{name:'Search orders'}).fill('NONEXISTENT');
 await expect(page.getByText('No matching orders')).toBeVisible();
 await page.getByRole('button',{name:'Clear filters',exact:true}).first().click();
 await expect(page.getByRole('link',{name:'SO-TEAM-101'})).toBeVisible();
 await page.getByRole('navigation',{name:'Breadcrumb'}).getByRole('link',{name:'Retailers',exact:true}).click();
 await expect(page.getByRole('heading',{name:'Your retailers'})).toBeVisible();
 await page.getByRole('link',{name:'Retailer orders',exact:true}).click();
 await expect(page.getByRole('heading',{name:'Retailer orders',exact:true})).toBeVisible();
});
