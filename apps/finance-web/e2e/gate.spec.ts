import {expect,test,type Page} from "@playwright/test";
const ROOT="/api/bff/api/v1/operations/gate";
const pass={id:"77777777-7777-4777-8777-777777777777",passNo:"GP-GATE-AUDIT",purpose:"CEMENT_DISPATCH",vehicleReg:"GR 7788-26",slipId:"88888888-8888-4888-8888-888888888888",slipNo:"LS-2026-000101",orderNo:"SO-2026-000101",party:"Tema Distributor",driverName:"Kofi Driver",note:null,status:"ON_SITE",enteredAt:new Date().toISOString(),enteredName:"Gate team",exitedAt:null,exitedName:null,exitRef:null,ticketNo:"TSP-AUDIT-1",ticketStatus:"DISPATCHED",slipStatus:"DISPATCHED",minutesOnSite:90,mayExit:true,exitReason:"Dispatched: check the invoice or issued waybill",documentRequired:true};
const slip={id:pass.slipId,slipNo:pass.slipNo,token:"AbCdEfGh12345678_aBcD-Ef",orderId:"99999999-9999-4999-8999-999999999999",orderNo:pass.orderNo,orderStatus:"LOADING",customerName:pass.party,customerCode:"CUS-1",quantity:"600",uom:"BAG",product:"Golden Cement 50 kg",tonnes:"30",status:"ISSUED",vehicleReg:pass.vehicleReg,driverName:pass.driverName,invoiceNo:"INV-GATE-AUDIT"};
async function login(page:Page,user="gate"){
  await page.goto("/api/auth/login?retry=1&returnTo=/operations/gate");await page.locator("#username").fill(user);await page.locator("#password").fill(process.env.E2E_PASSWORD??"Cement@2026!");await page.locator("#kc-login").click();await page.waitForURL("**/operations/gate**");await expect(page.getByRole("heading",{name:"Gate",exact:true})).toBeVisible();
}
async function board(page:Page,rows:unknown[]){await page.route(`**${ROOT}/on-site`,r=>r.fulfill({json:rows}));await page.route(`**${ROOT}/passes?*`,r=>r.fulfill({json:rows}));await page.route(`**${ROOT}/slips*`,r=>r.fulfill({json:[]}));}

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

test("arrival clearance drops down the slips as the guard types, and a scanned QR sent with Enter is taken as scanned",async({page})=>{
  await board(page,[]);const qr=`https://plant.example/verify/${slip.token}`;const checks:string[]=[];
  const waiting={...slip,id:"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",slipNo:"LS-2026-000109",orderNo:"SO-2026-000109",vehicleReg:"GN 2210-25",customerName:"Ho Traders"};
  const inYard={...slip,id:"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",slipNo:"LS-2026-000107",orderNo:"SO-2026-000107",vehicleReg:"GW 5521-24",status:"WEIGHED_IN"};
  const gone={...slip,id:"cccccccc-cccc-4ccc-8ccc-cccccccccccc",slipNo:"LS-2026-000105",orderNo:"SO-2026-000105",vehicleReg:"GT 1100-25",status:"DISPATCHED",dispatchedAt:new Date().toISOString()};
  const rows=[
    {slip:waiting,ready:false,cleared:false,problem:"Sales hasn't cleared this load: the payment isn't confirmed yet. Send the driver to the sales office.",pass:null},
    {slip,ready:true,cleared:true,problem:null,pass:null},
    {slip:inYard,ready:false,cleared:null,problem:null,pass:{...pass,id:"dddddddd-dddd-4ddd-8ddd-dddddddddddd",passNo:"GP-IN-1",vehicleReg:inYard.vehicleReg,slipId:inYard.id,slipNo:inYard.slipNo,mayExit:false,exitReason:"Waiting to load"}},
    {slip:gone,ready:false,cleared:null,problem:null,pass:{...pass,id:"eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee",passNo:"GP-OUT-1",vehicleReg:gone.vehicleReg,slipId:gone.id,slipNo:gone.slipNo,status:"LEFT",exitedAt:new Date().toISOString(),exitRef:"INV-GONE-1"}},
  ];
  await page.route(`**${ROOT}/slips*`,async r=>{const q=new URL(r.request().url()).searchParams.get("q")??"";
    if(q===qr){await new Promise(done=>setTimeout(done,800));return r.fulfill({json:[rows[1]]});}return r.fulfill({json:rows});});
  await page.route(`**${ROOT}/check?*`,r=>{const ref=new URL(r.request().url()).searchParams.get("ref")??"";checks.push(ref);
    return ref===qr||ref===slip.slipNo?r.fulfill({json:{slip,gate:{slip,mayEnter:true,cleared:true,problems:[]}}}):r.fulfill({status:404,json:{title:"Not found",detail:`No loading slip ${ref}`}});});
  await login(page);const scan=page.getByLabel("Arrival clearance",{exact:true});const list=page.getByRole("listbox",{name:"Loading slips"});
  await expect(scan).toBeFocused();await expect(list).toHaveCount(0);
  await scan.pressSequentially("LS-2026");
  const comeIn=list.getByRole("group",{name:"To come in"});await expect(comeIn).toContainText("Ready to come in");await expect(comeIn).toContainText("Not cleared");await expect(comeIn).toContainText("Send the driver to the sales office");
  await expect(list.getByRole("group",{name:"Inside now"})).toContainText("GP-IN-1");await expect(list.getByRole("group",{name:"Already in and out"})).toContainText("INV-GONE-1");
  await expect(page.getByText("Choose the slip from the list, or finish typing its number.",{exact:true})).toBeVisible();
  await page.screenshot({path:"test-results/gate-slip-dropdown-desktop.png",animations:"disabled"});
  await list.getByRole("option",{name:/GR 7788-26/}).click();
  await expect(scan).toHaveValue(slip.slipNo);await expect(list).toHaveCount(0);await expect(page.getByRole("button",{name:"Let in",exact:true})).toBeVisible();
  // A scanner types the QR and presses Enter before the list catches up: the scan is checked as scanned, never the older list's first slip.
  await scan.fill("LS-2026");await expect(list.getByRole("option")).toHaveCount(4);await scan.fill(qr);await scan.press("Enter");
  await expect(scan).toHaveValue(qr);await expect(list).toHaveCount(0);await expect(page.getByRole("button",{name:"Let in",exact:true})).toBeVisible();expect(checks).toContain(qr);
  // Arrow keys and Enter pick from a list that answers what was typed.
  await scan.fill("LS-2026");await expect(list).not.toHaveAttribute("aria-busy","true");await expect(list.getByRole("option")).toHaveCount(4);await scan.press("ArrowDown");await scan.press("Enter");
  await expect(scan).toHaveValue(slip.slipNo);await expect(page.getByRole("button",{name:"Let in",exact:true})).toBeVisible();
  await page.setViewportSize({width:390,height:844});await scan.fill("LS-202");await expect(list.getByRole("option")).toHaveCount(4);
  const box=await page.locator(".slip-search-pop").boundingBox();expect(box&&box.x>=0&&box.x+box.width<=390).toBe(true);
  await page.screenshot({path:"test-results/gate-slip-dropdown.png",animations:"disabled"});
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

test("exit requires a document and a mismatched document stops the exit until it is corrected",async({page})=>{
  await board(page,[pass]);let exited=false;
  await page.route(`**${ROOT}/check?*`,r=>r.fulfill({json:{slip:{...slip,status:"DISPATCHED"},gate:{mayEnter:false,problems:[],cleared:true},pass}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit-check`,r=>r.fulfill({json:{mayExit:true,code:null,reason:pass.exitReason,documentRequired:true,invoiceNo:slip.invoiceNo,waybills:["WB-TSP-AUDIT-1"]}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit`,r=>{if(r.request().postDataJSON().reference!==slip.invoiceNo)return r.fulfill({status:422,json:{title:"Request not allowed",code:"DOCUMENT_MISMATCH",detail:"That document does not match this truck's invoice or issued waybill."}});exited=true;return r.fulfill({json:{...pass,status:"LEFT"}});});
  await login(page);await page.getByRole("button",{name:"Let out",exact:true}).click();const dialog=page.getByRole("dialog",{name:`Let ${pass.vehicleReg} out`});const exit=dialog.getByRole("button",{name:"Let out",exact:true});
  await expect(exit).toBeDisabled();const ref=dialog.getByLabel("Invoice or issued waybill number / QR",{exact:true});await ref.fill("INV-WRONG");
  await expect(dialog.getByText("Not this truck's invoice or waybill.",{exact:true})).toBeVisible();await expect(exit).toBeDisabled();expect(exited).toBe(false);
  await ref.fill("wb-tsp-audit-1");await expect(dialog.getByText("Matches waybill WB-TSP-AUDIT-1.",{exact:true})).toBeVisible();
  await ref.fill(slip.invoiceNo);await expect(dialog.getByText("Matches the invoice.",{exact:true})).toBeVisible();await exit.click();await expect(dialog).not.toBeVisible();expect(exited).toBe(true);
});

test("oversight remains read-only and gate screens fit a phone in both themes",async({page})=>{
  await board(page,[pass]);await login(page,"opsupervisor");
  await expect(page.getByRole("button",{name:"Other vehicle in",exact:true})).toHaveCount(0);await expect(page.getByRole("button",{name:"Let out",exact:true})).toHaveCount(0);
  await page.getByText(pass.vehicleReg,{exact:true}).click();const details=page.getByRole("dialog");await expect(details.getByRole("button",{name:/record exit/})).toHaveCount(0);await page.keyboard.press("Escape");
  await page.setViewportSize({width:390,height:844});
  for(const mode of ["Use light mode","Use dark mode"]){await page.getByRole("button",{name:mode,exact:true}).click();expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);}
  await page.screenshot({path:"test-results/gate-mobile-audit.png",fullPage:true,animations:"disabled"});
});
