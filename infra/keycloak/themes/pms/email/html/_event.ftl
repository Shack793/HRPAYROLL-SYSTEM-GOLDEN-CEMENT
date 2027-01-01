<#import "template.ftl" as layout>
<#macro notice kicker title what>
<#assign first = (user.firstName)!"">
<@layout.emailLayout kicker=kicker title=title icon="!" tone="warn" preheader="${what}. If this wasn't you, tell your system administrator now.">
<p style="margin:0 0 14px">${first?has_content?then("Hello " + first + ",", "Hello,")}</p>
<p style="margin:0 0 14px">${what}.</p>
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="border-collapse:collapse;margin:4px 0 6px">
<tr><td style="padding:9px 0;border-bottom:1px solid #eee4d2;color:#8a7c66;font-size:13.5px;width:38%">When</td><td style="padding:9px 0;border-bottom:1px solid #eee4d2;color:#1d160c;font-weight:650;font-size:14px">${event.date?datetime?string("EEE d MMM yyyy, HH:mm")}</td></tr>
<#if event.ipAddress?has_content><tr><td style="padding:9px 0;border-bottom:1px solid #eee4d2;color:#8a7c66;font-size:13.5px">From address</td><td style="padding:9px 0;border-bottom:1px solid #eee4d2;color:#1d160c;font-weight:650;font-size:14px">${event.ipAddress}</td></tr></#if>
<#if user.username?has_content><tr><td style="padding:9px 0;color:#8a7c66;font-size:13.5px">Sign-in</td><td style="padding:9px 0;color:#1d160c;font-weight:650;font-size:14px">${user.username}</td></tr></#if>
</table>
<@layout.note title="Was this you?">Then there's nothing to do. If it wasn't, tell your system administrator straight away so they can lock the account.</@layout.note>
</@layout.emailLayout>
</#macro>
