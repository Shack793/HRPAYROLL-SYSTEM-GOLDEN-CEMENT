import {expect,test,type Page} from '@playwright/test';
test.use({viewport:{width:1280,height:1000}});
test.beforeEach(({page})=>{page.setDefaultTimeout(20000);});
async function login(page:Page,user:string,path:string){
 await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(path)}`,{waitUntil:'domcontentloaded'});
 await page.locator('#username').fill(user);await page.locator('#password').fill(process.env.E2E_PASSWORD??'Cement@2026!');await page.locator('#kc-login').click();
 await page.waitForURL(u=>u.origin==='http://localhost:3000'&&!u.pathname.startsWith('/api/auth/'),{waitUntil:'domcontentloaded'});
}

test('sales has no loading step: a confirmed order waits for the distributor\'s trucks, the warehouse loads them and the gate bills them',async({page})=>{
 test.setTimeout(120000);
 const keyWarnings:string[]=[];
 page.on('console',m=>{if(m.text().includes('unique "key"'))keyWarnings.push(m.text());});
 await login(page,'salesofficer','/sales/day');
 const orders=await(await page.request.get('/api/bff/api/v1/sales/orders?status=ALL&size=20')).json();
 const real=await(await page.request.get(`/api/bff/api/v1/sales/orders/${orders.items[0].id}`)).json();
 const slip={...(real.slips[0]??{}),id:'44444444-4444-4444-8444-444444444444',slipNo:'LS-BROWSER-1',truckSeq:1,sku:'CEM-BROWSER',quantity:'600',uom:'BAG',status:'ISSUED',vehicleReg:'GR 4521-22',driverName:'Kofi Asante',holdReason:null,netKg:null};
 // Without the weighbridge: paid and approved, the second truck not named yet.
 let detail={...real,weighbridgeDispatch:false,order:{...real.order,status:'CONFIRMED',customerName:'Tema Depot Distributors'},
  slips:[slip,{...slip,id:'55555555-5555-4555-8555-555555555555',slipNo:'LS-BROWSER-2',truckSeq:2,vehicleReg:null,driverName:null}],checks:[],claims:[],notices:[],invoices:[],
  can:{...real.can,edit:false,cancel:false,approve:false,submit:false,reschedule:false,assignTrucks:false}};
 const calls:string[]=[];
 await page.route(`**/api/bff/api/v1/sales/orders/${real.order.id}`,r=>r.fulfill({json:detail}));
 await page.route(`**/api/bff/api/v1/sales/orders/${real.order.id}/{send-for-loading,mark-loaded}`,async r=>{calls.push(r.request().url());await r.fulfill({status:404,json:{}});});

 await page.goto(`/sales/orders/${real.order.id}`,{waitUntil:'domcontentloaded'});
 await expect(page.getByText("Waiting for Tema Depot Distributors' truck",{exact:true})).toBeVisible();
 await expect(page.getByRole('link',{name:'View loading slip'}).first()).toBeVisible();
 await expect(page.getByRole('button',{name:'Send for loading'})).toHaveCount(0);
 await expect(page.getByRole('button',{name:'Mark as loaded'})).toHaveCount(0);
 await expect(page.getByText('Ready to send for loading')).toHaveCount(0);

 // Both trucks named: ready, with nothing for sales to press.
 detail={...detail,slips:detail.slips.map((s:typeof slip)=>({...s,vehicleReg:s.vehicleReg??'GT 8812-21',driverName:s.driverName??'Yaw Mensah'}))};
 await page.reload({waitUntil:'domcontentloaded'});
 await expect(page.getByText('Ready to load',{exact:true})).toBeVisible();
 await expect(page.getByText('Paid and approved. Trucks come with their loading slips.')).toBeVisible();
 await expect(page.getByRole('button',{name:'Send for loading'})).toHaveCount(0);

 // The first truck in started the loading; the warehouse loaded it. Nobody marks the order loaded.
 detail={...detail,order:{...detail.order,status:'LOADING'},slips:detail.slips.map((s:typeof slip,i:number)=>i===0?{...s,status:'LOADED',bagsLoaded:'600'}:s)};
 await page.reload({waitUntil:'domcontentloaded'});
 await expect(page.getByText('Loading at the plant',{exact:true})).toBeVisible();
 await expect(page.getByText("The warehouse loads each truck. It's billed as it leaves the gate.",{exact:false})).toBeVisible();
 await expect(page.getByRole('button',{name:'Mark as loaded'})).toHaveCount(0);

 // Both out through the gate, billed as they left.
 detail={...detail,order:{...detail.order,status:'DISPATCHED'},slips:detail.slips.map((s:typeof slip)=>({...s,status:'DISPATCHED'}))};
 await page.reload({waitUntil:'domcontentloaded'});
 await expect(page.getByText('Every truck has left the plant',{exact:false})).toBeVisible();
 expect(calls).toEqual([]);
 expect(keyWarnings).toEqual([]);
});
