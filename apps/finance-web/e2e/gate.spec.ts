import {expect,test,type Page} from "@playwright/test";
const ROOT="/api/bff/api/v1/operations/gate";
const pass={id:"77777777-7777-4777-8777-777777777777",passNo:"GP-GATE-AUDIT",purpose:"CEMENT_DISPATCH",vehicleReg:"GR 7788-26",slipId:"88888888-8888-4888-8888-888888888888",slipNo:"LS-2026-000101",orderNo:"SO-2026-000101",party:"Tema Distributor",driverName:"Kofi Driver",note:null,status:"ON_SITE",enteredAt:new Date().toISOString(),enteredName:"Gate team",exitedAt:null,exitedName:null,exitRef:null,ticketNo:"TSP-AUDIT-1",ticketStatus:"DISPATCHED",slipStatus:"DISPATCHED",minutesOnSite:90,mayExit:true,exitReason:"Dispatched: check the invoice or issued waybill",documentRequired:true};
const slip={id:pass.slipId,slipNo:pass.slipNo,token:"AbCdEfGh12345678_aBcD-Ef",orderId:"99999999-9999-4999-8999-999999999999",orderNo:pass.orderNo,orderStatus:"LOADING",customerName:pass.party,customerCode:"CUS-1",quantity:"600",uom:"BAG",product:"Golden Cement 50 kg",tonnes:"30",status:"ISSUED",vehicleReg:pass.vehicleReg,driverName:pass.driverName,invoiceNo:"INV-GATE-AUDIT"};
async function login(page:Page,user="weighbridge"){
  await page.goto("/api/auth/login?retry=1&returnTo=/operations/gate");await page.locator("#username").fill(user);await page.locator("#password").fill(process.env.E2E_PASSWORD??"Cement@2026!");await page.locator("#kc-login").click();await page.waitForURL("**/operations/gate**");await expect(page.getByRole("heading",{name:"Gate",exact:true})).toBeVisible();
}
async function board(page:Page,rows:unknown[]){await page.route(`**${ROOT}/on-site`,r=>r.fulfill({json:rows}));await page.route(`**${ROOT}/passes?*`,r=>r.fulfill({json:rows}));await page.route(`**${ROOT}/slips*`,r=>r.fulfill({json:[]}));}

const ago=(m:number)=>new Date(Date.now()-m*60_000).toISOString();
const ok=(s:typeof slip)=>({slip:s,mayEnter:true,cleared:true,problems:[]});

test("arrival clearance takes the vehicle number, and a changed plate never leaves the previous truck's admit button active",async({page})=>{
  await board(page,[]);let posted="";const asked:string[]=[];
  const other={...slip,id:"abababab-abab-4bab-8bab-abababababab",slipNo:"LS-2026-000150",orderNo:"SO-2026-000150",vehicleReg:"GN 1100-25"};
  await page.route(`**${ROOT}/vehicle?*`,r=>{const reg=new URL(r.request().url()).searchParams.get("reg")??"";asked.push(reg);
    if(reg.replace(/[\s-]/g,"").toUpperCase()==="GR778826")return r.fulfill({json:{vehicleReg:slip.vehicleReg,slip,gate:ok(slip),others:[]}});
    return r.fulfill({json:{vehicleReg:other.vehicleReg,slip:other,gate:{slip:other,mayEnter:false,cleared:false,problems:["Not cleared by sales"]},others:[]}});});
  await page.route(`**${ROOT}/cement`,r=>{posted=r.request().postDataJSON().ref;return r.fulfill({status:201,json:{...pass,slipStatus:"ISSUED",mayExit:false,exitReason:"To weigh in"}});});
  await login(page);const box=page.getByLabel("Arrival clearance",{exact:true});const verdict=page.locator('div[aria-live="polite"]');
  await expect(box).toHaveAttribute("placeholder","Vehicle number, e.g. GR 4521-22");
  // Typed as the guard reads it: no spaces, lower case. The slip it is here for comes up.
  await box.fill("gr778826");await expect(page.getByRole("button",{name:"Let in",exact:true})).toBeVisible();
  await expect(verdict).toContainText("Let GR 7788-26 in");await expect(verdict).toContainText("SO-2026-000101 · LS-2026-000101");expect(asked).toContain("gr778826");
  await box.fill("GN 1100-25");await expect(page.getByRole("button",{name:"Let in",exact:true})).toHaveCount(0);
  await expect(page.getByText("Not cleared by sales",{exact:true})).toBeVisible();
  await box.fill("GR 7788-26");await page.getByRole("button",{name:"Let in",exact:true}).click();
  await expect.poll(()=>posted).toBe(slip.slipNo);await expect(box).toHaveValue("");
});

test("arrival clearance lists each truck once as the guard types, and a picked truck or a scanned QR is checked by its plate",async({page})=>{
  await board(page,[]);const qr=`https://plant.example/verify/${slip.token}`;const asked:string[]=[];
  const waiting={...slip,id:"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",slipNo:"LS-2026-000109",orderNo:"SO-2026-000109",vehicleReg:"GN 2210-25",customerName:"Ho Traders"};
  const inYard={...slip,id:"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",slipNo:"LS-2026-000107",orderNo:"SO-2026-000107",vehicleReg:"GW 5521-24",status:"WEIGHED_IN"};
  const gone={...slip,id:"cccccccc-cccc-4ccc-8ccc-cccccccccccc",slipNo:"LS-2026-000105",orderNo:"SO-2026-000105",vehicleReg:"GT 1100-25",status:"DISPATCHED",dispatchedAt:ago(60)};
  // The truck on the open slip has been before: its earlier trip is not listed again.
  const earlier={...gone,id:"ffffffff-ffff-4fff-8fff-ffffffffffff",slipNo:"LS-2026-000099",orderNo:"SO-2026-000099",vehicleReg:slip.vehicleReg};
  const left=(s:typeof gone,id:string,no:string,ref:string)=>({...pass,id,passNo:no,vehicleReg:s.vehicleReg,slipId:s.id,slipNo:s.slipNo,status:"LEFT",exitedAt:ago(50),exitRef:ref});
  const rows=[
    {slip:waiting,ready:false,cleared:false,problem:"Sales hasn't cleared this load: the payment isn't confirmed yet. Send the driver to the sales office.",pass:null},
    {slip,ready:true,cleared:true,problem:null,pass:null},
    {slip:inYard,ready:false,cleared:null,problem:null,pass:{...pass,id:"dddddddd-dddd-4ddd-8ddd-dddddddddddd",passNo:"GP-IN-1",vehicleReg:inYard.vehicleReg,slipId:inYard.id,slipNo:inYard.slipNo,mayExit:false,exitReason:"Waiting to load"}},
    {slip:gone,ready:false,cleared:null,problem:null,pass:left(gone,"eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee","GP-OUT-1","INV-GONE-1")},
    {slip:earlier,ready:false,cleared:null,problem:null,pass:left(earlier,"12121212-1212-4212-8212-121212121212","GP-OUT-0","INV-EARLIER")},
  ];
  await page.route(`**${ROOT}/slips*`,async r=>{const q=new URL(r.request().url()).searchParams.get("q")??"";
    if(q===qr){await new Promise(done=>setTimeout(done,800));return r.fulfill({json:[rows[1]]});}
    if(q.replace(/[\s-]/g,"").toUpperCase()==="GR778826")return r.fulfill({json:[rows[1],rows[4]]});return r.fulfill({json:rows});});
  await page.route(`**${ROOT}/vehicle?*`,r=>{const reg=new URL(r.request().url()).searchParams.get("reg")??"";asked.push(reg);
    return r.fulfill({json:{vehicleReg:slip.vehicleReg,slip,gate:ok(slip),others:[]}});});
  await login(page);const box=page.getByLabel("Arrival clearance",{exact:true});const list=page.getByRole("listbox",{name:"Trucks"});
  await expect(box).toBeFocused();await expect(list).toHaveCount(0);
  await box.pressSequentially("G");
  await expect(list.getByRole("option")).toHaveCount(4);await expect(list.getByRole("option",{name:/GR 7788-26/})).toHaveCount(1);
  const comeIn=list.getByRole("group",{name:"To come in"});await expect(comeIn).toContainText("Ready to come in");await expect(comeIn).toContainText("Not cleared");
  await expect(list.getByRole("group",{name:"Inside now"})).toContainText("GP-IN-1");await expect(list.getByRole("group",{name:"Already in and out"})).toContainText("INV-GONE-1");
  await expect(list).not.toContainText("INV-EARLIER");
  await expect(page.getByText("Choose the truck from the list, or finish typing its number.",{exact:true})).toBeVisible();
  await page.screenshot({path:"test-results/gate-vehicle-dropdown-desktop.png",animations:"disabled"});
  await list.getByRole("option",{name:/GR 7788-26/}).click();
  await expect(box).toHaveValue("GR 7788-26");await expect(list).toHaveCount(0);await expect(page.getByRole("button",{name:"Let in",exact:true})).toBeVisible();
  expect(asked).toContain("GR 7788-26");
  // A scanner may still read the slip's QR and press Enter before the list catches up: it is checked as scanned.
  await box.fill("G");await expect(list.getByRole("option")).toHaveCount(4);await box.fill(qr);await box.press("Enter");
  await expect(box).toHaveValue(qr);await expect(list).toHaveCount(0);await expect(page.getByRole("button",{name:"Let in",exact:true})).toBeVisible();expect(asked).toContain(qr);
  // Arrow keys and Enter pick from a list that answers what was typed.
  await box.fill("G");await expect(list).not.toHaveAttribute("aria-busy","true");await expect(list.getByRole("option")).toHaveCount(4);await box.press("ArrowDown");await box.press("Enter");
  await expect(box).toHaveValue("GR 7788-26");await expect(page.getByRole("button",{name:"Let in",exact:true})).toBeVisible();
  // The whole plate of one listed truck: the list gets out of the way of the check, and a click brings it back.
  await box.fill("G");await expect(list.getByRole("option")).toHaveCount(4);
  const answered=page.waitForResponse(r=>r.url().includes("/gate/slips")&&new URL(r.url()).searchParams.get("q")==="GR 7788-26");
  await box.fill("GR 7788-26");await answered;await expect(list).toHaveCount(0);await expect(page.getByRole("button",{name:"Let in",exact:true})).toBeVisible();
  await box.click();await expect(list.getByRole("option")).toHaveCount(1);await box.press("Escape");
  await page.setViewportSize({width:390,height:844});await box.fill("GR");await expect(list.getByRole("option")).toHaveCount(4);
  const pop=await page.locator(".slip-search-pop").boundingBox();expect(pop&&pop.x>=0&&pop.x+pop.width<=390).toBe(true);
  await page.screenshot({path:"test-results/gate-vehicle-dropdown.png",animations:"disabled"});
});

test("a truck back on a new slip comes in on it with its last trip shown, and the guard can take the other slip the driver hands over",async({page})=>{
  await board(page,[]);let posted="";const asked:(string|null)[]=[];
  const fresh={...slip,id:"f1f1f1f1-f1f1-4f1f-8f1f-f1f1f1f1f1f1",slipNo:"LS-2026-000140",orderNo:"SO-2026-000140"};
  const later={...slip,id:"f2f2f2f2-f2f2-4f2f-8f2f-f2f2f2f2f2f2",slipNo:"LS-2026-000141",orderNo:"SO-2026-000141",customerName:"Ho Traders",quantity:"400"};
  const lastTrip={...pass,status:"LEFT",slipNo:"LS-2026-000101",exitedAt:ago(40),exitRef:"INV-GATE-AUDIT"};
  await page.route(`**${ROOT}/vehicle?*`,r=>{const named=new URL(r.request().url()).searchParams.get("slip");asked.push(named);
    const s=named===later.slipNo?later:fresh;return r.fulfill({json:{vehicleReg:slip.vehicleReg,slip:s,gate:ok(s),lastTrip,others:[s===fresh?later:fresh]}});});
  await page.route(`**${ROOT}/cement`,r=>{posted=r.request().postDataJSON().ref;return r.fulfill({status:201,json:{...pass,passNo:"GP-2026-000400",slipNo:posted}});});
  await login(page);const box=page.getByLabel("Arrival clearance",{exact:true});const verdict=page.locator('div[aria-live="polite"]');
  await box.fill("GR 7788-26");
  await expect(verdict).toContainText("Let GR 7788-26 in");await expect(verdict).toContainText("SO-2026-000140 · LS-2026-000140");
  await expect(verdict).toContainText(/Back again: left at \S+ on LS-2026-000101\./);await expect(verdict).toContainText("Last trip");
  await page.screenshot({path:"test-results/gate-vehicle-back-again.png",animations:"disabled"});
  // The driver hands over the other slip: the guard takes it, and the first waits.
  await page.getByRole("button",{name:"Use LS-2026-000141 instead",exact:true}).click();
  await expect(verdict).toContainText("SO-2026-000141 · LS-2026-000141");await expect(page.getByRole("button",{name:"Use LS-2026-000140 instead",exact:true})).toBeVisible();
  expect(asked.at(-1)).toBe(later.slipNo);
  await page.getByRole("button",{name:"Let in",exact:true}).click();await expect.poll(()=>posted).toBe(later.slipNo);await expect(box).toHaveValue("");
});

test("a truck with no open slip is kept out, with when it last left, and an unknown plate once the guard presses Enter",async({page})=>{
  await board(page,[]);
  await page.route(`**${ROOT}/vehicle?*`,r=>{const reg=new URL(r.request().url()).searchParams.get("reg")??"";
    return r.fulfill({json:reg.includes("0000")?{vehicleReg:"GN 0000-01",others:[]}:{vehicleReg:slip.vehicleReg,lastTrip:{...pass,status:"LEFT",exitedAt:ago(25)},others:[]}});});
  await login(page);const box=page.getByLabel("Arrival clearance",{exact:true});const verdict=page.locator('div[aria-live="polite"]');
  // A truck the gate knows: said at once, even with the list still open.
  await box.fill("GR 7788-26");
  await expect(verdict).toContainText("No loading slip for GR 7788-26");await expect(verdict).toContainText(/Last left at \S+ on LS-2026-000101\./);
  await expect(page.getByRole("button",{name:"Let in",exact:true})).toHaveCount(0);
  // A plate it has never seen may be half typed: said once the guard presses Enter.
  await box.fill("GN 0000-01");await expect(verdict).toContainText("Choose the truck from the list, or finish typing its number.");
  await box.press("Enter");await expect(verdict).toContainText("No loading slip for GN 0000-01");await expect(verdict).toContainText("Cement trucks need a sales loading slip");
});

test("live clearance changes disable an open exit dialog",async({page})=>{
  await board(page,[pass]);let blocked=false;let exits=0;
  await page.route(`**${ROOT}/check?*`,r=>r.fulfill({json:{slip:{...slip,status:"DISPATCHED"},gate:{mayEnter:false,problems:[],cleared:true},pass}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit-check`,r=>r.fulfill({json:{mayExit:!blocked,code:blocked?"TICKET_REJECTED":null,reason:blocked?"The supervisor rejected this ticket. Correct it before exit.":pass.exitReason,documentRequired:true,invoiceNo:slip.invoiceNo,waybills:[]}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit`,r=>{exits++;return r.fulfill({json:{...pass,status:"LEFT"}});});
  await login(page);await page.getByRole("button",{name:"Let out",exact:true}).click();const dialog=page.getByRole("dialog",{name:`Let ${pass.vehicleReg} out`});
  await expect(dialog.getByRole("button",{name:"Let out",exact:true})).toBeEnabled();blocked=true;
  await expect(dialog.getByRole("button",{name:"Let out",exact:true})).toBeDisabled({timeout:10_000});
  await expect(dialog.getByRole("alert")).toContainText("supervisor rejected");expect(exits).toBe(0);
});

test("a dispatched truck leaves with nothing typed, and its waybill is downloaded or printed for the road",async({page})=>{
  await board(page,[pass]);let reference:string|null|undefined;let saved:unknown=null;let pdfs=0;const ticket="12121212-1212-4212-8212-121212121212";
  const state={ready:true,printed:false,printedAt:null,bulk:false,sealNos:null,driverLicence:null as string|null};
  await page.route(`**${ROOT}/check?*`,r=>r.fulfill({json:{slip:{...slip,status:"DISPATCHED"},gate:{mayEnter:false,problems:[],cleared:true},pass}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit-check`,r=>r.fulfill({json:{mayExit:true,code:null,reason:pass.exitReason,documentRequired:true,invoiceNo:slip.invoiceNo,waybills:["WB-TSP-AUDIT-1"],waybillTicket:ticket}}));
  await page.route(`**/api/bff/api/v1/operations/weighbridge/tickets/${ticket}/waybill`,r=>{if(r.request().method()==="PUT"){saved=r.request().postDataJSON();state.driverLicence=(saved as {driverLicence:string}).driverLicence;}return r.fulfill({json:state});});
  await page.route(`**/api/bff/api/v1/operations/weighbridge/tickets/${ticket}/waybill.pdf`,r=>{pdfs++;return r.fulfill({contentType:"application/pdf",body:"%PDF-1.4\n%%EOF\n"});});
  await page.route(`**${ROOT}/passes/${pass.id}/exit`,r=>{reference=r.request().postDataJSON().reference;return r.fulfill({json:{...pass,status:"LEFT"}});});
  await login(page);await page.getByRole("button",{name:"Let out",exact:true}).click();const dialog=page.getByRole("dialog",{name:`Let ${pass.vehicleReg} out`});
  // Nothing to type: the invoice is on record, and the waybill is there to download or print.
  await expect(dialog.getByLabel("Invoice or issued waybill number / QR",{exact:true})).toHaveCount(0);
  await expect(dialog.getByText(slip.invoiceNo,{exact:true})).toBeVisible();
  const waybill=dialog.getByRole("region",{name:"Waybill"});await expect(waybill).toContainText("WB-TSP-AUDIT-1");
  await waybill.getByLabel("Driver's licence",{exact:true}).fill("G 0123 4567");
  // A download isn't routed by the test, so the server's side of it (the first print is stored) is played here.
  const download=page.waitForEvent("download");await waybill.getByRole("button",{name:"Download",exact:true}).click();const file=await download;
  expect(file.suggestedFilename()).toBe("WB-TSP-AUDIT-1.pdf");expect(file.url()).toContain(`/weighbridge/tickets/${ticket}/waybill.pdf`);
  expect(saved).toEqual({sealNos:null,driverLicence:"G 0123 4567"});state.printed=true;
  // Printed once, it is stored: printing again gives the same document.
  await expect(waybill).toContainText("the same document every time",{timeout:10_000});
  await waybill.getByRole("button",{name:"Print",exact:true}).click();await expect.poll(()=>pdfs).toBeGreaterThanOrEqual(1);
  await dialog.getByRole("button",{name:"Let out",exact:true}).click();await expect(dialog).not.toBeVisible();expect(reference).toBeNull();
});

test("a Golden Cement truck gets its waybill at the gate before its first print, and is invoiced only after delivery",async({page})=>{
  await board(page,[pass]);let reference:string|null|undefined;const ticket="34343434-3434-4434-8434-343434343434";
  await page.route(`**${ROOT}/check?*`,r=>r.fulfill({json:{slip:{...slip,status:"DISPATCHED",invoiceNo:null,companyTruck:true},gate:{mayEnter:false,problems:[],cleared:true},pass}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit-check`,r=>r.fulfill({json:{mayExit:true,code:null,reason:"Golden Cement delivery: invoiced once the distributor confirms delivery",documentRequired:false,invoiceNo:null,waybills:[],waybillTicket:ticket}}));
  await page.route(`**/api/bff/api/v1/operations/weighbridge/tickets/${ticket}/waybill`,r=>r.fulfill({json:{ready:true,printed:false,printedAt:null,bulk:false,sealNos:null,driverLicence:null}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit`,r=>{reference=r.request().postDataJSON().reference;return r.fulfill({json:{...pass,status:"LEFT"}});});
  await login(page);await page.getByRole("button",{name:"Let out",exact:true}).click();const dialog=page.getByRole("dialog",{name:`Let ${pass.vehicleReg} out`});
  await expect(dialog.getByRole("region",{name:"Waybill"})).toContainText(`WB-${pass.ticketNo}`);
  await expect(dialog.getByText("once the distributor confirms delivery",{exact:true})).toBeVisible();
  await expect(dialog.getByLabel("Document (optional)",{exact:true})).toHaveCount(0);
  await dialog.getByRole("button",{name:"Let out",exact:true}).click();await expect(dialog).not.toBeVisible();expect(reference).toBeNull();
});

test("a weighed-out truck with no invoice yet leaves on its loading slip, which issues its invoice",async({page})=>{
  await board(page,[pass]);let reference:string|null|undefined;
  await page.route(`**${ROOT}/check?*`,r=>r.fulfill({json:{slip:{...slip,status:"DISPATCHED",invoiceNo:null},gate:{mayEnter:false,problems:[],cleared:true},pass}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit-check`,r=>r.fulfill({json:{mayExit:true,code:null,reason:"Weighed out: check the loading slip; its invoice is issued as you let it out",documentRequired:true,invoiceNo:null,waybills:[],slipNo:slip.slipNo}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit`,r=>{reference=r.request().postDataJSON().reference;return r.fulfill({json:{...pass,status:"LEFT",exitRef:slip.invoiceNo}});});
  await login(page);await page.getByRole("button",{name:"Let out",exact:true}).click();const dialog=page.getByRole("dialog",{name:`Let ${pass.vehicleReg} out`});
  await expect(dialog.getByText("Letting it out issues its invoice. The waybill goes with the driver.")).toBeVisible();
  await expect(dialog.getByText(slip.slipNo,{exact:true}).first()).toBeVisible();
  await dialog.getByRole("button",{name:"Let out",exact:true}).click();await expect(dialog).not.toBeVisible();expect(reference).toBeNull();
});

test("a cement truck that breaks down before loading hands its slip back, then leaves empty when it's towed",async({page})=>{
  const inside={...pass,slipStatus:"WEIGHED_IN",mayExit:false,exitCode:"NOT_DISPATCHED",exitReason:"At the loading bay",tareKg:"15000"};
  const broken={...inside,tareKg:null,brokeDownAt:ago(1),breakdownReason:"Gearbox failed on the bay",brokeDownName:"Kofi Boakye",mayExit:true,exitCode:null,exitReason:"Broke down: let it out when it's towed or repaired"};
  let broke=false;let reason="";let exitBody:{reference?:string|null}|null=null;
  const now=()=>broke?broken:inside;
  await page.route(`**${ROOT}/on-site`,r=>r.fulfill({json:[now()]}));await page.route(`**${ROOT}/passes?*`,r=>r.fulfill({json:[now()]}));await page.route(`**${ROOT}/slips*`,r=>r.fulfill({json:[]}));
  await page.route(`**${ROOT}/check?*`,r=>r.fulfill({json:{slip:{...slip,status:broke?"ISSUED":"WEIGHED_IN",vehicleReg:broke?null:slip.vehicleReg},gate:{mayEnter:false,problems:[],cleared:true},pass:broke?null:inside}}));
  await page.route(`**${ROOT}/passes/${pass.id}/breakdown`,r=>{reason=r.request().postDataJSON().reason;broke=true;return r.fulfill({json:broken});});
  await page.route(`**${ROOT}/passes/${pass.id}/exit-check`,r=>r.fulfill({json:{mayExit:true,code:null,reason:broken.exitReason,documentRequired:false,invoiceNo:null,waybills:[]}}));
  await page.route(`**${ROOT}/passes/${pass.id}/exit`,r=>{exitBody=r.request().postDataJSON();return r.fulfill({json:{...broken,status:"LEFT",exitRef:"Broke down"}});});
  await login(page);
  await page.getByRole("row",{name:new RegExp(pass.vehicleReg)}).click();
  await page.getByRole("button",{name:"Truck broke down"}).click();
  const dialog=page.getByRole("dialog",{name:`${pass.vehicleReg} broke down`});
  await expect(dialog).toContainText(`Slip ${pass.slipNo} goes back to ${pass.party}`);
  const record=dialog.getByRole("button",{name:"Record breakdown"});await expect(record).toBeDisabled();
  await dialog.getByLabel("What happened").fill("Gearbox failed on the bay");await record.click();
  await expect.poll(()=>reason).toBe("Gearbox failed on the bay");await expect(dialog).not.toBeVisible();
  await expect(page.getByText("Let out when towed or repaired",{exact:true})).toBeVisible();
  await expect(page.getByRole("button",{name:"Truck broke down"})).toHaveCount(0);
  await page.keyboard.press("Escape");
  const row=page.getByRole("row",{name:new RegExp(pass.vehicleReg)});
  await expect(row.getByText("Broke down",{exact:true})).toBeVisible();await expect(row).toContainText(`Slip ${pass.slipNo} back with the distributor`);
  await row.getByRole("button",{name:"Let out",exact:true}).click();
  const out=page.getByRole("dialog",{name:`Let ${pass.vehicleReg} out`});
  await expect(out).toContainText("Broke down: it leaves empty, towed or repaired.");await expect(out).toContainText("Empty");
  await out.getByRole("button",{name:"Let out",exact:true}).click();await expect(out).not.toBeVisible();
  expect(exitBody).toEqual({reference:null});
});

test("oversight remains read-only and gate screens fit a phone in both themes",async({page})=>{
  await board(page,[pass]);await login(page,"opsupervisor");
  await expect(page.getByRole("button",{name:"Other vehicle in",exact:true})).toHaveCount(0);await expect(page.getByRole("button",{name:"Let out",exact:true})).toHaveCount(0);
  await page.getByText(pass.vehicleReg,{exact:true}).click();const details=page.getByRole("dialog");await expect(details.getByRole("button",{name:/record exit/})).toHaveCount(0);await page.keyboard.press("Escape");
  await page.setViewportSize({width:390,height:844});
  for(const mode of ["Use light mode","Use dark mode"]){await page.getByRole("button",{name:mode,exact:true}).click();expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);}
  await page.screenshot({path:"test-results/gate-mobile-audit.png",fullPage:true,animations:"disabled"});
});
