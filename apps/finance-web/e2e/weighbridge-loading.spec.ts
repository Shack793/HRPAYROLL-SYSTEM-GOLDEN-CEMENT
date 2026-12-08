import {expect,test,type Page} from '@playwright/test';
test.use({viewport:{width:1280,height:1000}});
test.beforeEach(({page})=>{page.setDefaultTimeout(20000);});
async function login(page:Page,user:string){
 await page.goto('/api/auth/login',{waitUntil:'domcontentloaded'});
 await page.locator('#username').fill(user);await page.locator('#password').fill(process.env.E2E_PASSWORD??'Cement@2026!');await page.locator('#kc-login').click();
 await page.waitForURL(u=>u.origin==='http://localhost:3000'&&!u.pathname.startsWith('/api/auth/'),{waitUntil:'domcontentloaded'});
}

const at='2026-12-06T09:30:00Z';
const base={orderId:'55555555-5555-4555-8555-555555555555',orderNo:'SO-BROWSER-W',sku:'CEM-BROWSER',quantity:'600',uom:'BAG',tonnes:'30',
 truckId:null,driverPhone:null,loadingPoint:1,scheduledDate:'2026-12-06',holdReason:null,loadedAt:null,bagsLoaded:null,
 tareKg:null,grossKg:null,netKg:null,weighbridgeTicket:null,weighedInAt:null,dispatchedAt:null,invoiceNo:null};
// One truck weighed empty and full, one weighed empty and loading now, one that left before the weighbridge was used.
const weighed={...base,id:'66666666-6666-4666-8666-666666666661',slipNo:'LS-BROWSER-W1',truckSeq:1,status:'DISPATCHED',vehicleReg:'GR 4521-22',driverName:'Kofi Asante',
 tareKg:'15020',grossKg:'45005',netKg:'29985',bagsLoaded:'600',weighbridgeTicket:'WB-T-BROWSER',weighedInAt:at,loadedAt:at,dispatchedAt:at,invoiceNo:'INV-BROWSER-1'};
const loading={...base,id:'66666666-6666-4666-8666-666666666662',slipNo:'LS-BROWSER-W2',truckSeq:2,status:'WEIGHED_IN',vehicleReg:'GT 7788-21',driverName:'Ama Mensah',
 tareKg:'14800',weighbridgeTicket:'WB-T-BROWSER-2',weighedInAt:at};
const unweighed={...base,id:'66666666-6666-4666-8666-666666666663',slipNo:'LS-BROWSER-W3',truckSeq:3,status:'DISPATCHED',vehicleReg:'AS 1200-19',driverName:'Yaw Boateng',
 netKg:'30000',dispatchedAt:at,invoiceNo:'INV-BROWSER-2'};

test('with the weighbridge on, sales never sends for loading or marks loaded: weights drive the order',async({page})=>{
 test.setTimeout(120000);
 await login(page,'salesofficer');
 const orders=await(await page.request.get('/api/bff/api/v1/sales/orders?status=ALL&size=20')).json();
 const real=await(await page.request.get(`/api/bff/api/v1/sales/orders/${orders.items[0].id}`)).json();
 const ready=[weighed,loading,unweighed].map(s=>({...base,id:s.id,slipNo:s.slipNo,truckSeq:s.truckSeq,vehicleReg:s.vehicleReg,driverName:s.driverName,status:'ISSUED'}));
 let detail={...real,weighbridgeDispatch:true,order:{...real.order,status:'CONFIRMED',tonnes:'90',trucks:3},slips:ready,checks:[],claims:[],notices:[],invoices:[],
  can:{...real.can,edit:false,cancel:false,approve:false,submit:false,reschedule:false,assignTrucks:false,sendForLoading:false,markLoaded:false}};
 await page.route(`**/api/bff/api/v1/sales/orders/${real.order.id}`,r=>r.fulfill({json:detail}));

 await page.goto(`/sales/orders/${real.order.id}`,{waitUntil:'domcontentloaded'});
 await expect(page.getByText('Ready to load',{exact:true})).toBeVisible();
 await expect(page.getByText('Paid and approved. Trucks come with their loading slips.',{exact:false})).toBeVisible();
 await expect(page.getByRole('button',{name:'Send for loading'})).toHaveCount(0);
 await expect(page.getByRole('button',{name:'Mark as loaded'})).toHaveCount(0);
 await expect(page.getByText('Weighed so far')).toHaveCount(0);

 // The weighbridge has weighed trucks: the order is loading without anyone pressing a button.
 detail={...detail,order:{...detail.order,status:'LOADING'},slips:[weighed,loading,unweighed]};
 await page.reload({waitUntil:'domcontentloaded'});
 await expect(page.getByText('2 of 3 trucks gone')).toBeVisible();
 await expect(page.getByRole('button',{name:'Mark as loaded'})).toHaveCount(0);
 await expect(page.getByText('Weighed so far')).toBeVisible();
 await expect(page.getByText('1 of 3 trucks · 1 not weighed')).toBeVisible();
 await expect(page.getByText('Less than ordered')).toBeVisible();
 const table=page.getByRole('table').filter({hasText:'Cement (net)'});
 const row=table.getByRole('row').filter({hasText:'GR 4521-22'});
 await expect(row.getByText('WB-T-BROWSER',{exact:true})).toBeVisible();
 await expect(row.getByText('15,020 kg')).toBeVisible();
 await expect(row.getByText('45,005 kg')).toBeVisible();
 await expect(row.getByText('29,985 kg')).toBeVisible();
 await expect(table.getByRole('row').filter({hasText:'GT 7788-21'}).getByText('Loading',{exact:true})).toBeVisible();
 await expect(table.getByRole('row').filter({hasText:'AS 1200-19'}).getByText('Not weighed')).toBeVisible();
 await expect(page.getByText('Weighed empty at 14,800 kg: loading now')).toBeVisible();
 await expect(page.getByText('Not weighed: left at the planned 30 t',{exact:false})).toBeVisible();
});

test('the distributor truck board shows what the weighbridge weighed on each truck',async({page})=>{
 test.setTimeout(120000);
 await login(page,'portal');
 await page.route('**/api/bff/api/v1/portal/tracking*',r=>r.fulfill({json:[weighed,loading,unweighed]}));
 await page.goto('/portal/tracking',{waitUntil:'domcontentloaded'});
 const truck=(reg:string)=>page.locator('article.portal-truck').filter({hasText:reg});
 await expect(truck('GR 4521-22').getByText('Cement weighed')).toBeVisible();
 await expect(truck('GR 4521-22').getByText('29,985 kg')).toBeVisible();
 await expect(truck('GR 4521-22').getByText('(29.99 t)')).toBeVisible();
 await expect(truck('GT 7788-21').getByText('Empty weight')).toBeVisible();
 await expect(truck('GT 7788-21').getByText('14,800 kg')).toBeVisible();
 await expect(truck('GT 7788-21').getByText('Loading now')).toBeVisible();
 await expect(truck('AS 1200-19').getByText('Not weighed')).toBeVisible();
});
