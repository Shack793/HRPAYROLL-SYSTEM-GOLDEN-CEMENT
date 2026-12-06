import {expect,test,type Page} from '@playwright/test';
test.use({viewport:{width:1280,height:1000}});
test.beforeEach(({page})=>{page.setDefaultTimeout(20000);});
async function login(page:Page,user:string,path:string){
 await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(path)}`,{waitUntil:'domcontentloaded'});
 await page.locator('#username').fill(user);await page.locator('#password').fill(process.env.E2E_PASSWORD??'Cement@2026!');await page.locator('#kc-login').click();
 await page.waitForURL(u=>u.origin==='http://localhost:3000'&&!u.pathname.startsWith('/api/auth/'),{waitUntil:'domcontentloaded'});
}

test('the sales officer sends a confirmed order for loading, then marks it loaded',async({page})=>{
 test.setTimeout(120000);
 const keyWarnings:string[]=[];
 page.on('console',m=>{if(m.text().includes('unique "key"'))keyWarnings.push(m.text());});
 await login(page,'salesofficer','/sales/day');
 const orders=await(await page.request.get('/api/bff/api/v1/sales/orders?status=ALL&size=20')).json();
 const real=await(await page.request.get(`/api/bff/api/v1/sales/orders/${orders.items[0].id}`)).json();
 const slip={...(real.slips[0]??{}),id:'44444444-4444-4444-8444-444444444444',slipNo:'LS-BROWSER-1',truckSeq:1,sku:'CEM-BROWSER',quantity:'600',uom:'BAG',status:'ISSUED',vehicleReg:'GR 4521-22',driverName:'Kofi Asante',holdReason:null,netKg:null};
 // Before the weighbridge dispatches trucks: marking the order loaded sends them.
 let detail={...real,weighbridgeDispatch:false,order:{...real.order,status:'CONFIRMED'},slips:[slip,{...slip,id:'55555555-5555-4555-8555-555555555555',slipNo:'LS-BROWSER-2',truckSeq:2,vehicleReg:'GT 8812-21'}],checks:[],claims:[],notices:[],invoices:[],
  can:{...real.can,edit:false,cancel:false,approve:false,submit:false,reschedule:false,assignTrucks:true,sendForLoading:true,markLoaded:false}};
 const calls:string[]=[];
 await page.route(`**/api/bff/api/v1/sales/orders/${real.order.id}`,r=>r.fulfill({json:detail}));
 await page.route(`**/api/bff/api/v1/sales/orders/${real.order.id}/send-for-loading`,async r=>{
  calls.push('send');expect(r.request().postDataJSON()).toEqual({note:'Both trucks at the gate'});
  detail={...detail,order:{...detail.order,status:'LOADING'},can:{...detail.can,sendForLoading:false,markLoaded:true}};
  await r.fulfill({json:detail.order});
 });
 await page.route(`**/api/bff/api/v1/sales/orders/${real.order.id}/mark-loaded`,async r=>{
  calls.push('loaded');expect(r.request().postDataJSON()).toEqual({slipIds:detail.slips.map((s:typeof slip)=>s.id)});
  detail={...detail,order:{...detail.order,status:'DISPATCHED'},slips:detail.slips.map((s:typeof slip)=>({...s,status:'DISPATCHED'})),can:{...detail.can,markLoaded:false,assignTrucks:false}};
  await r.fulfill({json:detail.order});
 });

 await page.goto(`/sales/orders/${real.order.id}`,{waitUntil:'domcontentloaded'});
 await expect(page.getByText('Ready to send for loading')).toBeVisible();
 await expect(page.getByRole('link',{name:'View loading slip'}).first()).toBeVisible();
 await page.getByRole('button',{name:'Send for loading'}).first().click();
 const send=page.getByRole('dialog');
 await send.getByRole('textbox').fill('Both trucks at the gate');
 await send.getByRole('button',{name:'Send for loading'}).click();
 await expect(page.getByText('Mark it loaded once the trucks are loaded',{exact:false})).toBeVisible();

 await page.getByRole('button',{name:'Mark as loaded'}).first().click();
 const loaded=page.getByRole('dialog');
 await expect(loaded.getByText('GR 4521-22')).toBeVisible();
 await expect(loaded.getByText('600 bags')).toHaveCount(2);
 await expect(loaded.getByRole('button',{name:'Mark as loaded'})).toBeDisabled();
 await loaded.getByRole('checkbox',{name:'Select all available trucks'}).check();
 await expect(loaded.getByText('2 selected',{exact:true})).toBeVisible();
 await loaded.getByRole('checkbox',{name:'GT 8812-21'}).uncheck();
 await expect(loaded.getByText('1 selected',{exact:true})).toBeVisible();
 await loaded.getByRole('checkbox',{name:'GT 8812-21'}).check();
 await loaded.getByRole('button',{name:'Mark as loaded'}).click();
 await expect(page.getByText('Every truck has left the plant',{exact:false})).toBeVisible();
 expect(calls).toEqual(['send','loaded']);
 expect(keyWarnings).toEqual([]);
});
