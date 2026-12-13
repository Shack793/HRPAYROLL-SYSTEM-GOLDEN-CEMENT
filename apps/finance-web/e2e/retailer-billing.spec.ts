import { expect,test,type Page } from "@playwright/test";

const account={id:"a-1",retailer_id:"retailer-1",account_no:"TDD-R-00001",name:"Efua Shop",email:"efua@example.gh",active:true,deleted_at:null,terms:"PREPAID",credit_limit:"0",outstanding:"500",advance:"200"};
const seller={name:"Tema Depot Distributors",code:"TDD",address:"Tema",phone:"0200000001",email:"owner@example.gh",bank_name:"",bank_account:"",bank_holder:"",momo_network:"",momo_number:"",momo_holder:"",payment_note:""};
const invoice={id:"i-1",account_id:"a-1",retailer_id:"retailer-1",account_no:account.account_no,order_id:"o-1",order_no:"RO-2026-000001",retailer_name:"Efua Shop",invoice_no:"TDD-INV-2026-000001",invoice_date:"2026-12-06",due_date:"2026-12-06",total:"1000",paid:"500",credited:"0",balance:"500",status:"ISSUED",payment_status:"PART_PAID",terms:"PREPAID",deposit_percent:"30",overdue:false};
const request={id:"r-1",account_id:"a-1",kind:"CREDIT_NOTE",invoice_id:"i-1",payment_id:null,amount:"50",reason:"Agreed damaged bags allowance",status:"PENDING",requested_by:"other-owner",requested_name:"Second Owner",decided_name:null,decision_note:null,document_no:null,created_at:"2026-12-06T08:00:00Z",account_no:account.account_no,retailer_name:"Efua Shop",settled_at:null,settlement_method:null,settlement_reference:null};
type Call={path:string;body:Record<string,unknown>};
async function setup(page:Page,calls:Call[]) {
  await page.route("**/api/bff/api/v1/portal/retailer-billing**",route=>{
    const req=route.request(),path=new URL(req.url()).pathname;
    if(req.method()!=="GET"){calls.push({path,body:req.postDataJSON()});return route.fulfill({json:{id:"saved",status:"PENDING"}});}
    return route.fulfill({json:{owner:true,me:"owner",seller,buyer:{name:account.name,email:account.email,account_no:account.account_no,active:true,created_at:"2026-11-01T00:00:00Z"},account,accounts:[account],invoices:[invoice],payments:[],requests:[request,{...request,id:"r-self",requested_by:"owner",requested_name:"Me",reason:"My own request"},{...request,id:"refund-1",kind:"REFUND",status:"APPROVED",decided_name:"Third Owner",document_no:"TDD-RF-2026-000001"}],settings:{default_terms:"PREPAID",deposit_percent:"30",credit_days:7},totals:{outstanding:"500",advance:"200",pending:0,overdue:"0"}}});
  });
  await page.goto("/api/auth/login?retry=1&returnTo=/portal/retailer-billing");
  await page.locator("#username").fill("portal");await page.locator("#password").fill(process.env.E2E_PASSWORD??"Cement@2026!");await page.locator("#kc-login").click();
  await page.waitForURL("**/portal/retailer-billing**");
  await expect(page.getByRole("heading",{name:"Retailer accounts & payments"})).toBeVisible();
}

test("owner configures payment destinations with confirmation and sets separate retailer credit terms",async({page})=>{
  const calls:Call[]=[];await setup(page,calls);
  await page.getByRole("button",{name:"Billing details",exact:true}).click();
  const settings=page.getByRole("dialog",{name:"Your retailer billing details"});
  await settings.getByLabel("Trading name",{exact:true}).fill("Tema Depot Trade");
  await settings.getByLabel("Bank name",{exact:true}).fill("Test Bank");
  await settings.getByLabel("Bank account number",{exact:true}).fill("123456789");
  await settings.getByLabel("Bank account holder",{exact:true}).fill("Tema Depot Distributors");
  const save=settings.getByRole("button",{name:"Save billing details"});await expect(save).toBeDisabled();
  await settings.getByRole("checkbox").check();await save.click();
  await expect(settings).not.toBeVisible();
  expect(calls.find(c=>c.path.endsWith("/settings"))?.body).toMatchObject({bankName:"Test Bank",bankAccount:"123456789",bankHolder:"Tema Depot Distributors",confirmDestinations:true});
  await page.getByRole("button",{name:"Payment terms",exact:true}).click();
  const terms=page.getByRole("dialog",{name:"Payment terms for Efua Shop"});
  await terms.getByLabel("Payment terms",{exact:true}).selectOption("CREDIT");
  await expect(terms.getByRole("button",{name:"Save payment terms"})).toBeDisabled();
  await terms.getByLabel("Credit limit (GHS)",{exact:true}).fill("2500");await terms.getByRole("button",{name:"Save payment terms"}).click();
  await expect(terms).not.toBeVisible();expect(calls.find(c=>c.path.endsWith("/terms"))?.body).toEqual({terms:"CREDIT",creditLimit:"2500"});
});

test("adjustments require another owner and refund payout requires an actual payment reference",async({page})=>{
  const calls:Call[]=[];await setup(page,calls);
  await page.getByRole("tab",{name:"Adjustments",exact:true}).click();
  const pending=page.getByRole("article").filter({hasText:"Requested by Second Owner"}).filter({hasText:"Credit note"});
  await pending.getByRole("button",{name:"Approve",exact:true}).click();
  const approve=page.getByRole("dialog",{name:"Approve this credit note?"});await approve.getByRole("button",{name:"Approve adjustment"}).click();
  await expect(approve).not.toBeVisible();expect(calls.find(c=>c.path.endsWith("/requests/r-1/decision"))?.body).toMatchObject({approve:true});
  const own=page.getByRole("article").filter({hasText:"My own request"});await expect(own.getByRole("button",{name:"Approve",exact:true})).toHaveCount(0);
  await page.getByRole("button",{name:"Record refund payout"}).click();
  const payout=page.getByRole("dialog",{name:"Record the refund payout"});const paid=payout.getByRole("button",{name:"Mark refund paid"});
  await expect(paid).toBeDisabled();await payout.getByLabel("Payout reference",{exact:true}).fill("MOMO-REFUND-001");await expect(paid).toBeDisabled();
  await payout.getByRole("checkbox").check();await paid.click();await expect(payout).not.toBeVisible();
  expect(calls.find(c=>c.path.endsWith("/requests/refund-1/settle"))?.body).toEqual({method:"BANK",reference:"MOMO-REFUND-001"});
});
