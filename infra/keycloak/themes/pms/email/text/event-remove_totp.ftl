<#ftl output_format="plainText">
Hello${(user.firstName)?has_content?then(" " + user.firstName, "")},

An authenticator app was removed from your Golden Cement sign-in on ${event.date?datetime?string("EEE d MMM yyyy, HH:mm")}<#if event.ipAddress?has_content> from ${event.ipAddress}</#if>.

If this was you, there is nothing to do. If it was not, tell your system administrator straight away.

Golden Cement will never ask for your password, PIN or one-time code by email, SMS or phone.
