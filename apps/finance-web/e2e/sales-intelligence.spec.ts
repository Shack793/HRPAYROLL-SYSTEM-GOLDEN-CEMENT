import {expect,test,type Page} from '@playwright/test';
import { financePath } from '../src/lib/paths';
async function login(page:Page,user:string){await page.goto(financePath('/api/auth/login?returnTo=/sales/intelligence'));await page.locator('#username').fill(user);await page.locator('#password').fill(process.env.E2E_PASSWORD??'Cement@2026!');await page.locator('#kc-login').click();}
for(const user of ['salesmanager','salesofficer'])test(`${user} intelligence sections, role actions and responsive layout`,async({page})=>{
 test.setTimeout(120000);const errors:string[]=[];page.on('pageerror',e=>errors.push(e.message));page.on('response',r=>{if(r.url().includes('/api/bff/')&&r.status()>=500)errors.push(r.url());});
 await login(page,user);await expect(page.getByRole('heading',{name:'Sales intelligence',exact:true})).toBeVisible();
 for(const name of ['Pipeline','Recovery plan','Forecast','Distributor health','Daily actions','Relationships','Prospects','Coaching','Field visits','Alerts']){
  await page.getByRole('tab',{name:new RegExp(`^${name}`)}).click();
  for(const width of [1440,390,320]){await page.setViewportSize({width,height:1000});expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1),`${name} ${width}`).toBe(true);}
 }
 await page.getByRole('tab',{name:'Coaching',exact:true}).click();await expect(page.getByRole('button',{name:'New coaching action'})).toHaveCount(user==='salesmanager'?1:0);
 await page.getByRole('tab',{name:'Prospects',exact:true}).click();await page.getByRole('button',{name:'Add prospect'}).click();
 const dialog=page.getByRole('dialog',{name:'Prospect details'});await dialog.getByRole('textbox',{name:'Business name'}).fill('Browser test prospect');await dialog.getByLabel('Expected tonnes').fill('120');let payload:any;
 await page.route('**/api/bff/api/v1/sales/intelligence/prospects',async r=>{payload=r.request().postDataJSON();await r.fulfill({json:{id:'test-prospect'}});});await dialog.getByRole('button',{name:'Save',exact:true}).click();await expect(dialog).not.toBeVisible();expect(payload.expectedTonnes).toBe(120);
 await page.getByRole('tab',{name:'Field visits',exact:true}).click();await page.getByRole('textbox',{name:'What was discussed and agreed'}).fill('Offline visit draft for testing');await page.reload();await page.getByRole('tab',{name:'Field visits',exact:true}).click();await expect(page.getByRole('textbox',{name:'What was discussed and agreed'})).toHaveValue('Offline visit draft for testing');
 await page.getByRole('textbox',{name:'What was discussed and agreed'}).fill('');
 expect(errors).toEqual([]);
});
test('cashiers cannot access sales intelligence API',async({page})=>{await login(page,'cashier');await expect(page).not.toHaveURL(/\/sales\/intelligence$/);const r=await page.request.get(financePath('/api/bff/api/v1/sales/intelligence'));expect(r.status()).toBe(403);});
