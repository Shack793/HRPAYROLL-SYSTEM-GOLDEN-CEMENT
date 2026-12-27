import {expect,test,type Page} from '@playwright/test';
test.use({viewport:{width:900,height:1000}});
test.beforeEach(({page})=>{page.setDefaultTimeout(20000);});
async function login(page:Page,user:string,path:string){
 await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(path)}`,{waitUntil:'domcontentloaded'});
 await page.locator('#username').fill(user);await page.locator('#password').fill(process.env.E2E_PASSWORD??'Cement@2026!');await page.locator('#kc-login').click();
 await page.waitForURL(u=>u.origin==='http://localhost:3000'&&!u.pathname.startsWith('/api/auth/'),{waitUntil:'domcontentloaded'});
}

for (const method of ['BANK_TRANSFER','MOMO']) {
test(`distributor waits for approval and reports ${method} with locked fields and required proof`,async({page})=>{
 test.setTimeout(120000);
 await login(page,'portal','/portal');
 const orders=await(await page.request.get('/api/bff/api/v1/portal/orders?status=ALL&size=10')).json();
 const detail=await(await page.request.get(`/api/bff/api/v1/portal/orders/${orders.items[0].id}`)).json();
 detail.order={...detail.order,status:'SUBMITTED',paymentMethod:method,total:'54000.00'};detail.paymentAmount='54000.00';detail.slips=[];detail.invoices=[];detail.notices=[];detail.can={...detail.can,approve:false,payNotice:false,cancel:false,edit:false};
 await page.route(`**/api/bff/api/v1/portal/orders/${detail.order.id}`,r=>r.fulfill({json:detail}));
 await page.route('**/api/bff/api/v1/portal/proformas',r=>r.fulfill({json:[detail.order]}));
 await page.route('**/api/bff/api/v1/portal/proformas/invoices',r=>r.fulfill({json:[]}));
 let sent=false;
 await page.route(`**/api/bff/api/v1/portal/orders/${detail.order.id}/payment-notices`,async r=>{sent=true;expect(r.request().method()).toBe('POST');expect(r.request().postData()).toContain('BROWSER-TRANSFER');expect(r.request().postData()).toContain(method);expect(r.request().postData()).toContain('proof.pdf');await r.fulfill({json:{id:'test-notice',status:'NEW'}});});
 await page.goto(`/portal/orders/${detail.order.id}`,{waitUntil:'domcontentloaded'});
 await expect(page.getByText("Don’t pay yet.", {exact:false})).toBeVisible({timeout:20000});
 await expect(page.getByRole('link',{name:'Pro-forma invoice',exact:true})).toHaveCount(0);
 await expect(page.getByRole('button',{name:"I've paid",exact:true})).toHaveCount(0);
 detail.order={...detail.order,status:"CREDIT_HOLD",decidedAt:new Date().toISOString()};detail.can.payNotice=true;
 await page.reload({waitUntil:"domcontentloaded"});
 await expect(page.getByRole("link",{name:"Pro-forma invoice",exact:true})).toBeVisible();
 await page.getByRole('button',{name:"I've paid",exact:true}).click();
 const dialog=page.getByRole('dialog',{name:'Tell us about your payment'});
 await expect(dialog.getByLabel('Amount paid (GH₵)')).toHaveValue('54,000.00');
 await expect(dialog.getByLabel('Amount paid (GH₵)')).toHaveAttribute('readonly','');
 await expect(dialog.getByLabel('How',{exact:true})).toHaveValue(method === 'MOMO' ? 'Mobile money' : 'Bank transfer or deposit');
 await expect(dialog.getByLabel('How',{exact:true})).toHaveAttribute('readonly','');
 await dialog.getByLabel('Reference').fill('BROWSER-TRANSFER');
 await expect(dialog.getByRole('button',{name:/Send/})).toBeDisabled();
 await dialog.locator('input[type="file"]').setInputFiles({name:'proof.pdf',mimeType:'application/pdf',buffer:Buffer.from('%PDF-1.4 proof')});
 await dialog.getByRole('button',{name:/Send/}).click();
 await expect(dialog).not.toBeVisible();expect(sent).toBe(true);
 await page.goto('/portal/orders',{waitUntil:'domcontentloaded'});
 await expect(page.getByRole('heading',{name:'Order documents'})).toBeVisible({timeout:20000});
 await expect(page.getByRole('link',{name:'Pro-forma PDF',exact:true}).first()).toBeVisible();
 for(const width of [1440,390,320]){await page.setViewportSize({width,height:1000});expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)).toBe(true);}
});

}

test('cashier reviews actual received amount before confirmation posts a receipt',async({page})=>{
 test.setTimeout(120000);
 await login(page,'cashier','/finance/receivables/notices');
 const notice={id:'11111111-1111-4111-8111-111111111111',order_id:'22222222-2222-4222-8222-222222222222',order_no:'SO-BROWSER-VERIFY',customer_id:'33333333-3333-4333-8333-333333333333',customer_name:'Payment flow browser test',customer_code:'CUS-BROWSER',amount:'54000.00',method:'BANK_TRANSFER',reference:'BROWSER-BANK-001',paid_on:'2026-11-29',status:'NEW',raised_name:'Distributor',has_slip:false,created_at:'2026-11-29T10:00:00Z',receipt_id:null,receipt_no:null,verified_amount:null};
 let body:any=null;
 await page.route('**/api/bff/api/v1/sales/payment-notices?*',r=>r.fulfill({json:body?[]:[notice]}));
 await page.route(`**/api/bff/api/v1/sales/payment-notices/${notice.id}`,async r=>{body=r.request().postDataJSON();await r.fulfill({json:{status:'CONFIRMED',receipt_no:'RCT-BROWSER',order_status:'CONFIRMED'}});});
 await page.goto('/finance/receivables/notices',{waitUntil:'domcontentloaded'});
 await page.getByRole('button',{name:'Review',exact:true}).click();
 const dialog=page.getByRole('dialog',{name:'Review payment'});await expect(dialog).toBeVisible();expect(body).toBeNull();
 await expect(dialog.getByLabel('Amount received (GHS)')).toHaveValue('54000.00');
 await page.setViewportSize({width:390,height:900});expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)).toBe(true);
 await dialog.getByRole('checkbox').check();
 await dialog.getByRole('button',{name:'Confirm & post receipt'}).click();
 await expect(dialog).not.toBeVisible();expect(body).toMatchObject({status:'CONFIRMED',verifiedAmount:'54000.00',receiptMethod:'BANK_TRANSFER'});
});

test('statements keep correct balances while newest transactions lead every page',async({page})=>{
 test.setTimeout(120000);
 await login(page,'portal','/portal');
 const source={overdue:'0',credit:'0',ageing:{current:'200',d30:'0',d60:'0',d90:'0',over90:'0'}};
 const statement={...source,from:'2026-11-01',to:'2026-11-30',opening:'0.00',closing:'200.00',lines:Array.from({length:20},(_,index)=>({date:`2026-11-${String(index+1).padStart(2,'0')}`,type:'INVOICE',docNo:`TX-${String(index+1).padStart(3,'0')}`,description:'Statement ordering check',debit:'10.00',credit:'0.00',balance:String((index+1)*10)}))};
 await page.route('**/api/bff/api/v1/portal/statement',route=>route.fulfill({json:statement}));
 await page.goto('/portal/account?tab=statement',{waitUntil:'domcontentloaded'});
 const rows=page.locator('table tbody tr');
 await expect(rows.first()).toContainText('TX-020',{timeout:20000});
 await expect(rows.first().locator('td').last()).toHaveText('200.00');
 await page.getByRole('button',{name:'Next page',exact:true}).click();
 await expect(rows.first()).toContainText('TX-005');
 await expect(rows.first().locator('td').last()).toHaveText('50.00');
 await expect(rows.last()).toContainText('Brought forward');
 await page.getByRole('button',{name:'Previous page',exact:true}).click();
 await expect(rows.first()).toContainText('TX-020');
});
