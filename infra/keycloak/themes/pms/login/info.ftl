<#--
  Keycloak's "info" page. Most often it is the first stop after someone opens the emailed link to set up
  their sign-in: it lists what the link will ask for, then a Continue button opens the first step.
  It also shows "your password is set", "this link has expired" and similar one-line notices.
-->
<#import "template.ftl" as layout>
<@layout.registrationLayout displayMessage=false; section>
<#if section = "header">
  <#if requiredActions??>${msg("pmsActionsTitle")}
  <#elseif messageHeader??>${kcSanitize(msg("${messageHeader}"))?no_esc}
  <#else>${message.summary}</#if>
<#elseif section = "subtitle">
  <#if requiredActions??>${msg("pmsActionsSubtitle")}</#if>
<#elseif section = "form">
  <div id="kc-info-message" class="pms-form">
    <#if requiredActions??>
      <ol class="pms-steps">
        <#list requiredActions as reqActionItem><li>${kcSanitize(msg("requiredAction.${reqActionItem}"))?no_esc}</li></#list>
      </ol>
    <#elseif messageHeader??>
      <p class="instruction pms-sub">${message.summary}</p>
    </#if>
    <#if !skipLink??>
      <#if pageRedirectUri?has_content>
        <a class="pms-btn pms-btn-primary" href="${pageRedirectUri}">${msg("backToApplication")}</a>
      <#elseif actionUri?has_content>
        <a class="pms-btn pms-btn-primary" href="${actionUri}">${msg("proceedWithAction")}</a>
      <#elseif (client.baseUrl)?has_content>
        <a class="pms-btn pms-btn-primary" href="${client.baseUrl}">${msg("backToApplication")}</a>
      </#if>
    </#if>
  </div>
</#if>
</@layout.registrationLayout>
