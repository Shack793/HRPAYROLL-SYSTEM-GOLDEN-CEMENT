<#import "template.ftl" as layout>
<#assign first = (user.firstName)!"">
<#assign expiry = linkExpirationFormatter(linkExpiration)>
<@layout.emailLayout kicker="Password reset" title="Reset your password" icon="🔑" tone="warn" preheader="Someone asked to reset your Golden Cement password. The link works for ${expiry}.">
<p style="margin:0 0 14px">${first?has_content?then("Hello " + first + ",", "Hello,")}</p>
<p style="margin:0 0 14px">Someone asked to reset the password for your Golden Cement sign-in<#if user.username?has_content> (<b style="color:#1d160c">${user.username}</b>)</#if>. If it was you, choose a new password here.</p>
<@layout.button href=link label="Choose a new password" tone="warn"/>
<p style="font-size:13.5px;color:#6f6250;margin:6px 0 0">The link works once, for ${expiry}.</p>
<@layout.note title="Wasn't you?">Ignore this email: your password stays the same. If it keeps happening, tell your system administrator.</@layout.note>
<@layout.fallback href=link/>
</@layout.emailLayout>
