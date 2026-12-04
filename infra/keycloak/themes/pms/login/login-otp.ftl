<#--
  The six-digit code: one plain input, which is the "otp" field Keycloak reads.
-->
<#import "template.ftl" as layout>
<@layout.registrationLayout displayMessage=!messagesPerField.existsError('totp'); section>
<#if section = "header">
    ${msg("pmsOtpTitle")}
<#elseif section = "subtitle">
    ${msg("pmsOtpSubtitle")}
<#elseif section = "form">
  <form id="kc-otp-login-form" class="pms-form" action="${url.loginAction}" method="post" novalidate data-pms-submit="${msg('pmsChecking')}">
    <input id="selectedCredentialId" type="hidden" name="selectedCredentialId" value="${otpLogin.selectedCredentialId!''}">
    <#if otpLogin.userOtpCredentials?size gt 1>
      <fieldset class="pms-choices">
        <legend>${msg("pmsOtpWhichDevice")}</legend>
        <#list otpLogin.userOtpCredentials as otpCredential>
          <label class="pms-choice">
            <input type="radio" name="pms-otp-device" value="${otpCredential.id}" data-pms-otp-device
                   <#if otpCredential.id == (otpLogin.selectedCredentialId!'')>checked</#if>>
            <span>${otpCredential.userLabel!msg("pmsOtpDevice")}</span>
          </label>
        </#list>
      </fieldset>
    </#if>

    <div class="pms-field">
      <label class="pms-sr" for="otp">${msg("loginOtpOneTime")}</label>
      <div class="pms-box">
        <input id="otp" name="otp" type="text" inputmode="numeric" autocomplete="one-time-code" autofocus maxlength="6" placeholder="${msg('loginOtpOneTime')}"
               <#if messagesPerField.existsError('totp')>aria-invalid="true" aria-describedby="input-error-otp"</#if>>
      </div>
      <#if messagesPerField.existsError('totp')>
        <p class="pms-error" id="input-error-otp" role="alert">${kcSanitize(messagesPerField.get('totp'))?no_esc}</p>
      <#else>
        <p class="pms-hint">${msg("pmsOtpHint")}</p>
      </#if>
    </div>

    <button class="pms-btn pms-btn-primary" name="login" id="kc-login" type="submit">${msg("pmsVerify")}</button>
  </form>
</#if>
</@layout.registrationLayout>
