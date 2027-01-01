<#import "template.ftl" as layout>
<#assign actions = requiredActions![]>
<#assign setPassword = actions?seq_contains("UPDATE_PASSWORD")>
<#assign first = (user.firstName)!"">
<#assign expiry = linkExpirationFormatter(linkExpiration)>
<#assign title = setPassword?then("Set your password", "Finish setting up your sign-in")>
<@layout.emailLayout kicker="Your Golden Cement sign-in" title=title icon="✓" tone="green" preheader="Choose your own password. The link works for ${expiry}.">
<p style="margin:0 0 14px">${first?has_content?then("Hello " + first + ",", "Hello,")}</p>
<#if setPassword>
<p style="margin:0 0 14px">You have a Golden Cement sign-in. Choose your own password to start using it.<#if user.username?has_content> Your username is <b style="color:#1d160c">${user.username}</b>.</#if></p>
<#else>
<p style="margin:0 0 14px">There's a step to finish before you can use your Golden Cement sign-in.</p>
</#if>
<#if (actions?size > 1) || !setPassword>
<p style="margin:0 0 6px">When you open the link you'll be asked to:</p>
<ul style="margin:0 0 6px;padding-left:20px">
<#list actions as a><li style="margin:0 0 4px">${msg("requiredAction.${a}")}</li></#list>
</ul>
</#if>
<@layout.button href=link label=setPassword?then("Set my password", "Finish setting up") tone="green"/>
<p style="font-size:13.5px;color:#6f6250;margin:6px 0 0">The link works once, for ${expiry}. After that, ask for a new one.</p>
<@layout.note title="Didn't expect this?">Ignore this email: nothing changes until the link is used.</@layout.note>
<@layout.fallback href=link/>
</@layout.emailLayout>
