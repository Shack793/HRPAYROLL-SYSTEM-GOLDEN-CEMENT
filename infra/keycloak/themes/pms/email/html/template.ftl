<#-- Golden Cement layout for every sign-in email. Styles are inline: many mail apps drop <style> blocks. -->
<#macro emailLayout kicker="" title="" icon="G" tone="gold" preheader="">
<#assign accent = (tone == "warn")?then("#b4532a", (tone == "green")?then("#2f7a52", "#a8741e"))>
<#assign iconBg = (tone == "warn")?then("linear-gradient(135deg,#f6c3a5,#c8623a)", (tone == "green")?then("linear-gradient(135deg,#a9e0c0,#2f8a5a)", "linear-gradient(135deg,#f8dc9d,#d29f45)"))>
<#assign iconFlat = (tone == "warn")?then("#d9774d", (tone == "green")?then("#3f9a68", "#e4b55c"))>
<#assign iconInk = (tone == "gold")?then("#3a2606", "#ffffff")>
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="x-apple-disable-message-reformatting">
<meta name="color-scheme" content="light only">
<title>${title}</title>
</head>
<body style="margin:0;padding:0;background:#efe7d8;-webkit-text-size-adjust:100%;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif">
<#if preheader?has_content><div style="display:none;max-height:0;overflow:hidden;opacity:0;font-size:1px;line-height:1px;color:#efe7d8">${preheader}</div></#if>
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="border-collapse:collapse;background:#efe7d8"><tr><td align="center" style="padding:0 0 26px">
<!--[if mso]><table role="presentation" width="600" align="center" cellpadding="0" cellspacing="0"><tr><td><![endif]-->
<div style="width:100%;max-width:600px;margin:0 auto;text-align:left">
  <div style="height:5px;line-height:5px;font-size:1px;background:#c9973f;background-image:linear-gradient(90deg,#8c5f17,#e9bd66,#8c5f17)">&nbsp;</div>
  <div style="background:#241a0c;background-image:radial-gradient(520px 220px at 88% -30%,rgba(233,189,102,.34),transparent 70%),linear-gradient(160deg,#241a0c,#3d2c12);padding:20px 24px 72px">
    <table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="border-collapse:collapse"><tr>
      <td valign="middle"><table role="presentation" cellpadding="0" cellspacing="0" style="border-collapse:collapse"><tr>
        <td valign="middle" style="width:44px;height:44px;border-radius:13px;background:#e4b55c;background-image:linear-gradient(135deg,#f8dc9d,#d29f45);color:#3a2606;font-weight:800;font-size:22px;text-align:center;line-height:44px">G</td>
        <td valign="middle" style="color:#f6e7c8;font-weight:800;font-size:15.5px;letter-spacing:.01em;padding-left:11px;line-height:1.15">Golden Cement<span style="display:block;color:#c9a466;font-weight:700;font-size:10px;letter-spacing:.18em;text-transform:uppercase;margin-top:4px">Ghana Ltd. · Tsopoli</span></td>
      </tr></table></td>
      <td align="right" valign="middle"><span style="display:inline-block;border:1px solid #8a6a35;color:#f3d79c;background:#33260f;font-weight:800;font-size:10px;letter-spacing:.14em;text-transform:uppercase;border-radius:999px;padding:7px 11px;white-space:nowrap">Sign-in</span></td>
    </tr></table>
  </div>
  <div style="background:#ffffff;border-radius:22px;margin:-52px 14px 0;padding:28px 26px 26px;box-shadow:0 14px 34px rgba(60,40,10,.13)">
    <div style="width:56px;height:56px;border-radius:18px;text-align:center;font-weight:800;font-size:25px;line-height:56px;color:${iconInk};background:${iconFlat};background-image:${iconBg}">${icon}</div>
    <#if kicker?has_content><p style="font-size:11px;font-weight:800;letter-spacing:.14em;text-transform:uppercase;color:${accent};margin:20px 0 0">${kicker}</p></#if>
    <#if title?has_content><h1 style="font-size:27px;line-height:1.18;margin:8px 0 10px;color:#1d160c;letter-spacing:-.015em;font-weight:800">${title}</h1></#if>
    <div style="font-size:15.5px;line-height:1.6;color:#4d4131">
      <#nested>
    </div>
  </div>
  <div style="margin:16px 26px 0;font-size:13px;line-height:1.6;color:#6f6250;text-align:center">Something not right? Ask your system administrator, or reply to the person who set up your account.</div>
  <div style="margin:16px 14px 0;border-radius:22px;background:#241a0c;background-image:linear-gradient(160deg,#21180b,#33250f);padding:24px 24px 22px;color:#bfae8c;font-size:12.5px;line-height:1.7">
    <div style="color:#f6e7c8;font-weight:800;font-size:14.5px;line-height:1.3">Golden Cement Ghana Ltd.<span style="display:block;color:#bfae8c;font-weight:500;font-size:12px">Tsopoli</span></div>
    <div style="height:1px;line-height:1px;font-size:1px;background:#4a3a1f;margin:14px 0">&nbsp;</div>
    <div><b style="color:#f6e7c8">Stay safe.</b> Golden Cement will never ask for your password, PIN, one-time code or bank details by email, SMS or phone.</div>
  </div>
  <div style="margin:16px 26px 0;font-size:11.5px;line-height:1.6;color:#8a7c66;text-align:center">You're getting this because you have a Golden Cement sign-in.<br>Sent automatically by the Golden Cement PMS.</div>
</div>
<!--[if mso]></td></tr></table><![endif]-->
</td></tr></table>
</body>
</html>
</#macro>

<#-- A main button, a secondary link and notes, in the same styles. -->
<#macro button href label tone="gold">
<#assign bg = (tone == "warn")?then("linear-gradient(180deg,#e0743f,#b4532a)", (tone == "green")?then("linear-gradient(180deg,#47a876,#2f7a52)", "linear-gradient(180deg,#d9a84f,#a8741e)"))>
<#assign flat = (tone == "warn")?then("#c8623a", (tone == "green")?then("#3a8f62", "#b8862f"))>
<div style="margin:22px 0 6px"><a href="${href}" style="display:inline-block;text-decoration:none;font-weight:750;font-size:16px;border-radius:14px;padding:15px 24px;color:#ffffff;background:${flat};background-image:${bg}">${label}</a></div>
</#macro>
<#macro note title="">
<div style="border-radius:16px;padding:14px 16px;margin:18px 0 0;background:#f7f1e5;border-left:4px solid #d29f45;font-size:14px;line-height:1.55;color:#4d4131"><#if title?has_content><b style="display:block;color:#1d160c;margin-bottom:3px">${title}</b></#if><#nested></div>
</#macro>
<#macro fallback href>
<p style="font-size:12px;line-height:1.5;color:#8a7c66;margin:16px 0 0">If the button doesn't work, copy this address into your browser:<br><a href="${href}" style="color:#a8741e;word-break:break-all;font-size:11px;line-height:1.45">${href}</a></p>
</#macro>
