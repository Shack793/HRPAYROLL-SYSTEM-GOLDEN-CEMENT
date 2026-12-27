import { expect, test, type Page } from '@playwright/test';

test.describe.configure({ mode: 'serial' });
async function login(page: Page) {
  await page.goto('/api/auth/login?returnTo=/portal');
  await page.locator('#username').fill('portal');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  // Owners open the Business lounge; retailers open their own home. Both start with the dashboard hero.
  await expect(page.locator('.overview-hero')).toBeVisible();
}
async function preference(page:Page,key:string,value:unknown) {
  const response=await page.request.put(`/api/bff/api/v1/portal/preferences/${key}`,{headers:{'x-pms-csrf':'1'},data:{value}});
  expect(response.ok()).toBeTruthy();
}

test('lounge, truck board and insights work in both themes and fit narrow screens', async ({ page }) => {
  test.setTimeout(120000);
  const errors:string[]=[];
  page.on('pageerror',e=>errors.push(e.message));
  page.on('response',r=>{if(r.url().includes('/api/bff/') && r.status()>=500)errors.push(`${r.status()} ${r.url()}`);});
  await login(page);
  for(const path of ['preferences','activity','tracking','insights']) expect((await page.request.get(`/api/bff/api/v1/portal/${path}`)).status(),path).toBe(200);
  await page.getByRole('group',{name:'Monthly purchases'}).getByRole('button').last().click();
  await expect(page.getByRole('dialog',{name:'Purchase details'})).toBeVisible();
  await page.keyboard.press('Escape');
  for(const theme of ['light','dark']) {
    await page.setViewportSize({width:1440,height:1000});
    await page.getByRole('button',{name:`Use ${theme} mode`}).click();
    for(const width of [1440,768,390,320]) {
      await page.setViewportSize({width,height:1000});
      await page.goto('/portal');
      await expect(page.locator('.portal-metric')).toHaveCount(4);
      await expect(page.getByRole('heading',{name:'Business lounge'})).toBeVisible();
      expect(await page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth+1),`${theme} ${width} home fits`).toBe(true);
      if(width===1440||width===390)await page.screenshot({path:`/private/tmp/golden-lounge-${theme}-${width}.png`,fullPage:true,animations:'disabled'});
      await page.goto('/portal/tracking');
      await expect(page.getByRole('heading',{name:'Your truck board'})).toBeVisible();
      expect(await page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth+1),`${theme} ${width} trucks fit`).toBe(true);
      if(width<768)await expect(page.getByRole('navigation',{name:'Quick navigation'})).toBeVisible();
    }
  }
  expect(errors).toEqual([]);
});

test('notification read state, favourites and motion settings persist',async({page})=>{
  await login(page);
  const original=await(await page.request.get('/api/bff/api/v1/portal/preferences')).json();
  try {
    await preference(page,'templates',[]);
    const orders=await(await page.request.get('/api/bff/api/v1/portal/orders?status=ALL&size=10')).json();
    expect(orders.items.length).toBeGreaterThan(0);
    await page.goto(`/portal/orders/${orders.items[0].id}`);
    await expect(page.getByRole('region',{name:'Order journey'})).toBeVisible();
    await page.getByRole('button',{name:'Save as favourite',exact:true}).click();
    await page.getByRole('textbox',{name:'Name',exact:true}).fill('Browser test regular order');
    await page.getByRole('button',{name:'Save favourite',exact:true}).click();
    await expect(page.getByRole('dialog',{name:'Save this order'})).not.toBeVisible();
    await page.goto('/portal/saved');
    await expect(page.getByRole('heading',{name:'Browser test regular order'})).toBeVisible();
    await page.reload();
    await expect(page.getByRole('link',{name:'Use this order'})).toBeVisible();
    await page.getByRole('button',{name:/^Notifications/}).click();
    const panel=page.getByRole('dialog',{name:'Your updates'});
    await expect(panel).toBeVisible();
    const mark=panel.getByRole('button',{name:'Mark all read'});
    if(await mark.isEnabled())await mark.click();
    await expect(panel.getByText('0 unread',{exact:true})).toBeVisible();
    await page.keyboard.press('Escape');
    await page.getByRole('button',{name:original.motion===false?'Enable portal animations':'Pause portal animations'}).click();
    await expect(page.locator('.portal-shell')).toHaveAttribute('data-motion',original.motion===false?'on':'off');
    await page.reload();
    await expect(page.locator('.portal-shell')).toHaveAttribute('data-motion',original.motion===false?'on':'off');
  } finally {
    await preference(page,'templates',original.templates??[]);
    await preference(page,'readIds',original.readIds??[]);
    await preference(page,'motion',original.motion??true);
  }
});

test('unfinished orders recover and submission requires review with a fresh quote',async({page})=>{
  await login(page);
  const orders=await(await page.request.get('/api/bff/api/v1/portal/orders?status=ALL&size=10')).json();
  await page.goto('/portal/order');
  const add=page.getByRole('button',{name:/^1 truck · /}).first();
  await expect(add).toBeVisible();
  await add.click();
  await page.getByRole('textbox',{name:'Notes for the plant (optional)'}).fill('Recovered browser draft');
  await expect(page.getByText('Draft saved on this device.',{exact:true})).toBeVisible();
  await page.context().setOffline(true);
  await expect(page.getByText("You're offline. Your draft stays on this device.")).toBeVisible();
  await page.context().setOffline(false);
  await page.reload();
  await expect(page.getByText('Unfinished order restored.')).toBeVisible();
  await expect(page.getByRole('textbox',{name:'Notes for the plant (optional)'})).toHaveValue('Recovered browser draft');
  let payload:any=null;
  await page.route('**/api/bff/api/v1/portal/orders',async route=>{
    if(route.request().method()!=='POST')return route.continue();
    payload=route.request().postDataJSON();
    return route.fulfill({json:orders.items[0]});
  });
  const send=page.getByRole('button',{name:'View order',exact:true});
  await expect(send).toBeEnabled();
  await send.click();
  const review=page.getByRole('dialog',{name:'Review your order'});
  await expect(review).toBeVisible();
  expect(payload).toBeNull();
  await review.getByRole('button',{name:'Confirm and send'}).click();
  await expect(page).toHaveURL(new RegExp(`/portal/orders/${orders.items[0].id}$`));
  expect(payload.submit).toBe(true);
  expect(payload.lines.length).toBeGreaterThan(0);
  expect(payload.notes).toBe('Recovered browser draft');
});

test('signing out leaves nothing behind: the next sign-in starts at home with no unfinished order',async({page})=>{
  await login(page);
  await page.goto('/portal/order');
  await page.getByRole('button',{name:/^1 truck · /}).first().click();
  await page.getByRole('textbox',{name:'Notes for the plant (optional)'}).fill('Left before signing out');
  await expect(page.getByText('Draft saved on this device.',{exact:true})).toBeVisible();
  // Signing out wipes the draft from the browser at once.
  await page.goto('/api/auth/logout');
  await expect(page).toHaveURL(/\/$/);
  // The welcome page clears it as it arrives, before its heading shows.
  await expect(page.getByRole('heading',{name:'Golden Cement SmartProSys'})).toBeVisible();
  expect(await page.evaluate(()=>Object.keys(localStorage).filter(k=>k.startsWith('golden-draft:')))).toEqual([]);
  // Back to the order page (Back, an old tab): sign-in is asked for, and it opens home, not the order.
  await page.goto('/portal/order');
  await page.locator('#username').fill('portal');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await expect(page.locator('.overview-hero')).toBeVisible();
  await expect(page).toHaveURL(/\/portal$/);
  // A draft a past sign-in left behind (signed out elsewhere, timed out) is gone too.
  await page.goto('/portal/order');
  await expect(page.getByText('Unfinished order restored.')).toHaveCount(0);
  await expect(page.getByRole('textbox',{name:'Notes for the plant (optional)'})).toHaveValue('');
  // Within one sign-in a reload still keeps the work (the test above).
});

test('a new sign-in forgets a draft an earlier one left, however that one ended',async({page})=>{
  await login(page);
  const key=await page.evaluate(()=>{const k=Object.keys(localStorage).find(x=>x.startsWith('golden-draft:'));return k??null;});
  expect(key).toBeNull();
  // An earlier session's draft still in the browser (it timed out, or was signed out from another device).
  await page.evaluate(()=>localStorage.setItem('golden-draft:someone:else:new',JSON.stringify({trucks:{},notes:'old'})));
  await page.context().clearCookies();
  await login(page);
  expect(await page.evaluate(()=>localStorage.getItem('golden-draft:someone:else:new'))).toBeNull();
});

test('viewer sees no ordering actions and reduced motion is honored',async({page})=>{
  await page.emulateMedia({reducedMotion:'reduce'});
  await page.route('**/api/bff/api/v1/portal/home',async route=>{
    const response=await route.fetch();const home=await response.json();
    await route.fulfill({response,json:{...home,access:'VIEWER'}});
  });
  await login(page);
  await expect(page.getByRole('link',{name:'Place an order',exact:true})).toHaveCount(0);
  await expect(page.getByRole('link',{name:'Saved orders',exact:true})).toHaveCount(0);
  expect(await page.locator('.portal-shell').evaluate(shell=>[shell,...shell.querySelectorAll('*')].filter(el=>getComputedStyle(el).animationName!=='none').length)).toBe(0);
  await page.goto('/portal/order');
  await expect(page.getByText('Ordering is managed by your buying team')).toBeVisible();
  await expect(page.getByRole('textbox',{name:/^Bags/})).toHaveCount(0);
});

test('delivery confirmation asks first and interrupted claim evidence retries without duplicate claims',async({page})=>{
  await login(page);
  const orders=await(await page.request.get('/api/bff/api/v1/portal/orders?status=ALL&size=10')).json();
  expect(orders.items.length).toBeGreaterThan(0);
  const order={...orders.items[0],status:'DISPATCHED'};
  const detail=await(await page.request.get(`/api/bff/api/v1/portal/orders/${order.id}`)).json();
  await page.route(`**/api/bff/api/v1/portal/orders/${order.id}`,route=>route.fulfill({json:{...detail,order,can:{...detail.can,confirmReceipt:true,claim:true}}}));
  await page.goto(`/portal/orders/${order.id}`);
  let confirmations=0,claims=0,uploads=0;
  await page.route(`**/api/bff/api/v1/portal/orders/${order.id}/received`,async route=>{confirmations++;await route.fulfill({json:{...order,status:'DELIVERED'}});});
  await page.getByRole('button',{name:'Confirm receipt',exact:true}).click();
  const confirmation=page.getByRole('dialog',{name:'Confirm your delivery'});
  await expect(confirmation).toBeVisible();
  expect(confirmations).toBe(0);
  await confirmation.getByRole('button',{name:'Back',exact:true}).click();
  const claimId='00000000-0000-4000-8000-000000000001';
  await page.route(`**/api/bff/api/v1/portal/orders/${order.id}/claims`,async route=>{claims++;await route.fulfill({json:{id:claimId,claimNo:'CLM-TEST-EVIDENCE'}});});
  await page.route(`**/api/bff/api/v1/portal/claims/${claimId}/photos`,async route=>{uploads++;await route.fulfill(uploads===1?{status:500,json:{title:'Upload interrupted',detail:'Retry the remaining attachment.'}}:{json:{id:'photo-test'}});});
  await page.getByRole('button',{name:'Report an issue',exact:true}).click();
  const dialog=page.getByRole('dialog',{name:'Report a problem with this delivery'});
  await dialog.getByRole('textbox',{name:'Tell us more'}).fill('One cement bag arrived broken.');
  await dialog.locator('input[type="file"]').setInputFiles({name:'delivery.png',mimeType:'image/png',buffer:Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jh0kAAAAASUVORK5CYII=','base64')});
  await expect(dialog.getByRole('button',{name:'Remove delivery.png'})).toBeVisible();
  await dialog.getByRole('button',{name:'Send',exact:true}).click();
  await expect(dialog.getByText('Claim saved. Press Send again to finish sending the photos.')).toBeVisible();
  await expect(dialog.getByRole('button',{name:'Send',exact:true})).toBeEnabled();
  await dialog.getByRole('button',{name:'Send',exact:true}).click();
  await expect(dialog).not.toBeVisible();
  expect(claims).toBe(1);
  expect(uploads).toBe(2);
});
