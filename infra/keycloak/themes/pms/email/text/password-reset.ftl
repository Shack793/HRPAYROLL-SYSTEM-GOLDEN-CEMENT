<#ftl output_format="plainText">
Hello${(user.firstName)?has_content?then(" " + user.firstName, "")},

Someone asked to reset the password for your Golden Cement sign-in<#if user.username?has_content> (${user.username})</#if>. If it was you, choose a new password here:

${link}

The link works once, for ${linkExpirationFormatter(linkExpiration)}. Wasn't you? Ignore this email: your password stays the same.

Golden Cement will never ask for your password, PIN or one-time code by email, SMS or phone.
