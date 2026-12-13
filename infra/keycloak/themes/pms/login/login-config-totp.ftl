<#import "template.ftl" as layout>
<@layout.registrationLayout bodyClass="pms-enrollment" displayMessage=false; section>
  <#if section = "header">
    ${msg("loginTotpTitle")}
  <#elseif section = "form">
    <dialog id="pms-enrollment-dialog" class="pms-enrollment-dialog" aria-labelledby="pms-enrollment-title" aria-describedby="pms-enrollment-description" open>
      <header class="pms-enrollment-header">
        <h1 id="pms-enrollment-title">${msg("loginTotpTitle")}</h1>
        <p id="pms-enrollment-description">${msg("pmsSetupDescription")}</p>
      </header>
      <div class="pms-enrollment-content">
        <#if message?has_content && message.type = 'error'>
          <p class="pms-error" role="alert">${kcSanitize(message.summary)?no_esc}</p>
        </#if>
        <ol class="pms-setup-progress" aria-label="${msg('pmsSetupProgress')}">
          <li data-pms-connect-label>${msg("pmsSetupConnectStep")}</li>
          <li data-pms-verify-label>${msg("pmsSetupVerifyStep")}</li>
        </ol>
        <section data-pms-connect>
          <p>${msg("pmsSetupScan")}</p>
          <img id="kc-totp-secret-qr-code" src="data:image/png;base64,${totp.totpSecretQrCode}" alt="${msg('pmsSetupQrAlt')}" width="220" height="220">
          <details class="pms-setup-manual">
            <summary>${msg("loginTotpUnableToScan")}</summary>
            <p>${msg("loginTotpManualStep2")}</p>
            <code id="pms-setup-key">${totp.totpSecretEncoded}</code>
            <button type="button" class="pms-btn pms-btn-ghost" data-pms-copy-key>${msg("pmsSetupCopy")}</button>
            <p>${msg("loginTotpType")}: ${msg("loginTotp." + totp.policy.type)} · ${totp.policy.digits} ${msg("loginTotpDigits")}</p>
          </details>
          <details class="pms-setup-help"><summary>${msg("pmsSetupNeedApp")}</summary><p>${msg("pmsSetupApps")}</p></details>
          <button type="button" class="pms-btn pms-btn-primary" data-pms-next hidden>${msg("pmsSetupAdded")}</button>
        </section>
        <form action="${url.loginAction}" method="post" id="kc-totp-settings-form" class="pms-form" data-pms-verify data-pms-submit="${msg('pmsChecking')}">
          <input type="hidden" name="totpSecret" value="${totp.totpSecret}">
          <#if mode??><input type="hidden" name="mode" value="${mode}"></#if>
          <div class="pms-field">
            <label for="totp">${msg("authenticatorCode")}</label>
            <div class="pms-box"><input id="totp" name="totp" type="text" inputmode="numeric" autocomplete="one-time-code" maxlength="${totp.policy.digits}" required
              aria-invalid="${messagesPerField.existsError('totp')?c}" <#if messagesPerField.existsError('totp')>aria-describedby="pms-totp-error"</#if>></div>
            <#if messagesPerField.existsError('totp')><p id="pms-totp-error" class="pms-error" role="alert">${kcSanitize(messagesPerField.get('totp'))?no_esc}</p></#if>
          </div>
          <div class="pms-field">
            <label for="userLabel">${msg("loginTotpDeviceName")}</label>
            <div class="pms-box"><input id="userLabel" name="userLabel" type="text" maxlength="60" autocomplete="off" value="${(userLabel!'')}" <#if totp.otpCredentials?size gte 1>required</#if>></div>
            <#if messagesPerField.existsError('userLabel')><p class="pms-error" role="alert">${kcSanitize(messagesPerField.get('userLabel'))?no_esc}</p></#if>
          </div>
          <button type="submit" id="saveTOTPBtn" class="pms-btn pms-btn-primary">${msg("pmsSetupVerify")}</button>
          <button type="button" class="pms-link" data-pms-back hidden>${msg("pmsSetupBack")}</button>
          <#if isAppInitiatedAction??>
            <button type="submit" class="pms-btn pms-btn-ghost" name="cancel-aia" value="true" formnovalidate>${msg("doCancel")}</button>
          <#else>
            <p class="pms-hint">${msg("pmsSetupRequired")}</p>
            <a class="pms-btn pms-btn-ghost" href="${url.loginRestartFlowUrl}">${msg("pmsSetupRestart")}</a>
          </#if>
        </form>
      </div>
    </dialog>
  </#if>
</@layout.registrationLayout>
