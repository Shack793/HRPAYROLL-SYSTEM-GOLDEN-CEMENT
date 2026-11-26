<#--
  The six-digit code. Six boxes that advance as you type, take a pasted code and submit on the last
  digit; they write into the single "otp" field Keycloak reads, which also works without JavaScript.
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
      <label for="otp">${msg("loginOtpOneTime")}</label>
      <div class="pms-otp" data-pms-otp="otp" role="group" aria-label="${msg('loginOtpOneTime')}" hidden>
        <#list 1..6 as i>
          <input type="text" inputmode="numeric" pattern="[0-9]*" maxlength="1" aria-label="${msg('pmsOtpDigit', i)}"
                 autocomplete="${(i == 1)?then('one-time-code', 'off')}" <#if messagesPerField.existsError('totp')>aria-invalid="true"</#if>>
        </#list>
      </div>
      <div class="pms-box" data-pms-otp-fallback>
        <input id="otp" name="otp" type="text" inputmode="numeric" autocomplete="one-time-code" autofocus maxlength="6"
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
