import {expect,test,type Page} from "@playwright/test";
const ROOT="/api/bff/api/v1/operations/gate";
const pass={id:"77777777-7777-4777-8777-777777777777",passNo:"GP-GATE-AUDIT",purpose:"CEMENT_DISPATCH",vehicleReg:"GR 7788-26",slipId:"88888888-8888-4888-8888-888888888888",slipNo:"LS-2026-000101",orderNo:"SO-2026-000101",party:"Tema Distributor",driverName:"Kofi Driver",note:null,status:"ON_SITE",enteredAt:new Date().toISOString(),enteredName:"Gate team",exitedAt:null,exitedName:null,exitRef:null,ticketNo:"TSP-AUDIT-1",ticketStatus:"DISPATCHED",slipStatus:"DISPATCHED",minutesOnSite:90,mayExit:true,exitReason:"Dispatched: check the invoice or issued waybill",documentRequired:true};
const slip={id:pass.slipId,slipNo:pass.slipNo,token:"AbCdEfGh12345678_aBcD-Ef",orderId:"99999999-9999-4999-8999-999999999999",orderNo:pass.orderNo,orderStatus:"LOADING",customerName:pass.party,customerCode:"CUS-1",quantity:"600",uom:"BAG",product:"Golden Cement 50 kg",tonnes:"30",status:"ISSUED",vehicleReg:pass.vehicleReg,driverName:pass.driverName,invoiceNo:"INV-GATE-AUDIT"};
async function login(page:Page,user="gate"){
  await page.goto("/api/auth/login?retry=1&returnTo=/operations/gate");await page.locator("#username").fill(user);await page.locator("#password").fill(process.env.E2E_PASSWORD??"Cement@2026!");await page.locator("#kc-login").click();await page.waitForURL("**/operations/gate**");await expect(page.getByRole("heading",{name:"Gate",exact:true})).toBeVisible();
}
async function board(page:Page,rows:unknown[]){await page.route(`**${ROOT}/on-site`,r=>r.fulfill({json:rows}));await page.route(`**${ROOT}/passes?*`,r=>r.fulfill({json:rows}));}

test("arrival scans use the full QR and a changed scan never leaves the previous truck's admit button active",async({page})=>{
  await board(page,[]);let posted="";
  const qr=`https://plant.example/verify/${slip.token}`;
  await page.route(`**${ROOT}/check?*`,r=>{const ref=new URL(r.request().url()).searchParams.get("ref");return r.fulfill({json:{slip,gate:{slip,mayEnter:ref===qr,cleared:ref===qr,problems:ref===qr?[]:["Not cleared by sales"]}}});});
  await page.route(`**${ROOT}/cement`,r=>{posted=r.request().postDataJSON().ref;return r.fulfill({status:201,json:{...pass,slipStatus:"ISSUED",mayExit:false,exitReason:"To weigh in"}});});
  await login(page);const scan=page.getByLabel("Arrival clearance",{exact:true});await scan.fill(qr);
  await expect(page.getByRole("button",{name:"Let in",exact:true})).toBeVisible();
  await scan.fill("LS-OTHER-TRUCK");await expect(page.getByRole("button",{name:"Let in",exact:true})).toHaveCount(0);
  await expect(page.getByText("Not cleared by sales",{exact:true})).toBeVisible();
  await scan.fill(qr);await page.getByRole("button",{name:"Let in",exact:true}).click();
  await expect.poll(()=>posted).toBe(slip.slipNo);await expect(scan).toHaveValue("");
});

test("live clearance changes disable an open exit dialog",async({page})=>{
  await board(page,[pass]);let blocked=false;let exits=0;
  await page.route(`**${ROOT}/check?*`,r=>r.fulfill({json:{slip:{...slip,status:"DISPATCHED"},gate:{mayEnter:false,problems:[],cleared:true},pass}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit-check`,r=>r.fulfill({json:{mayExit:!blocked,code:blocked?"TICKET_REJECTED":null,reason:blocked?"The supervisor rejected this ticket. Correct it before exit.":pass.exitReason,documentRequired:true,invoiceNo:slip.invoiceNo,waybills:[]}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit`,r=>{exits++;return r.fulfill({json:{...pass,status:"LEFT"}});});
  await login(page);await page.getByRole("button",{name:"Let out",exact:true}).click();const dialog=page.getByRole("dialog",{name:`Let ${pass.vehicleReg} out`});
  await dialog.getByLabel("Invoice or issued waybill number / QR",{exact:true}).fill(slip.invoiceNo);
  await expect(dialog.getByRole("button",{name:"Let out",exact:true})).toBeEnabled();blocked=true;
  await expect(dialog.getByRole("button",{name:"Let out",exact:true})).toBeDisabled({timeout:10_000});
  await expect(dialog.getByRole("alert")).toContainText("supervisor rejected");expect(exits).toBe(0);
});

test("exit requires a document and keeps a mismatched document on screen for correction",async({page})=>{
  await board(page,[pass]);let exited=false;
  await page.route(`**${ROOT}/check?*`,r=>r.fulfill({json:{slip:{...slip,status:"DISPATCHED"},gate:{mayEnter:false,problems:[],cleared:true},pass}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit-check`,r=>r.fulfill({json:{mayExit:true,code:null,reason:pass.exitReason,documentRequired:true,invoiceNo:slip.invoiceNo,waybills:["WB-TSP-AUDIT-1"]}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit`,r=>{if(r.request().postDataJSON().reference!==slip.invoiceNo)return r.fulfill({status:422,json:{title:"Request not allowed",code:"DOCUMENT_MISMATCH",detail:"That document does not match this truck's invoice or issued waybill."}});exited=true;return r.fulfill({json:{...pass,status:"LEFT"}});});
  await login(page);await page.getByRole("button",{name:"Let out",exact:true}).click();const dialog=page.getByRole("dialog",{name:`Let ${pass.vehicleReg} out`});const exit=dialog.getByRole("button",{name:"Let out",exact:true});
  await expect(exit).toBeDisabled();const ref=dialog.getByLabel("Invoice or issued waybill number / QR",{exact:true});await ref.fill("INV-WRONG");await exit.click();
  await expect(page.getByText("That document does not match this truck's invoice or issued waybill.",{exact:true})).toBeVisible();await expect(dialog).toBeVisible();expect(exited).toBe(false);
  await ref.fill(slip.invoiceNo);await exit.click();await expect(dialog).not.toBeVisible();expect(exited).toBe(true);
});

test("oversight remains read-only and gate screens fit a phone in both themes",async({page})=>{
  await board(page,[pass]);await login(page,"opsupervisor");
  await expect(page.getByRole("button",{name:"Other vehicle in",exact:true})).toHaveCount(0);await expect(page.getByRole("button",{name:"Let out",exact:true})).toHaveCount(0);
  await page.getByText(pass.vehicleReg,{exact:true}).click();const details=page.getByRole("dialog");await expect(details.getByRole("button",{name:/record exit/})).toHaveCount(0);await page.keyboard.press("Escape");
  await page.setViewportSize({width:390,height:844});
  for(const mode of ["Use light mode","Use dark mode"]){await page.getByRole("button",{name:mode,exact:true}).click();expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);}
  await page.screenshot({path:"test-results/gate-mobile-audit.png",fullPage:true,animations:"disabled"});
});
