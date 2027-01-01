<#ftl output_format="plainText">
<#assign actions = requiredActions![]>
<#assign setPassword = actions?seq_contains("UPDATE_PASSWORD")>
Hello${(user.firstName)?has_content?then(" " + user.firstName, "")},

<#if setPassword>You have a Golden Cement sign-in. Choose your own password to start using it.<#if user.username?has_content> Your username is ${user.username}.</#if><#else>There's a step to finish before you can use your Golden Cement sign-in.</#if>
<#if (actions?size > 1) || !setPassword>

When you open the link you'll be asked to:
<#list actions as a>- ${msg("requiredAction.${a}")}
</#list></#if>

${setPassword?then("Set your password", "Finish setting up")}: ${link}

The link works once, for ${linkExpirationFormatter(linkExpiration)}. Didn't expect this? Ignore this email: nothing changes until the link is used.

Golden Cement will never ask for your password, PIN or one-time code by email, SMS or phone.
