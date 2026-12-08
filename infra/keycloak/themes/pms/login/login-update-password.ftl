<#--
  Choose a new password (first sign-in after Manage Staff creates an account, a reset, or a change from
  the Profile page). The checklist is built from the realm's own password policy, so what the page
  accepts is what Keycloak accepts. "Not a common password" is checked against the same list Keycloak blocks
  (rebuilt in the browser from pms-common.js); the maximum length only shows up once a password goes over it.
-->
<#import "template.ftl" as layout>
<@layout.registrationLayout displayMessage=!messagesPerField.existsError('password','password-confirm'); section>
<#if section = "header">
    ${msg("updatePasswordTitle")}
<#elseif section = "subtitle">
    <#if isAppInitiatedAction??>${msg("pmsNewPasswordSubtitleChange")}<#else>${msg("pmsNewPasswordSubtitle")}</#if>
<#elseif section = "form">
  <#assign who = (auth.attemptedUsername)!''>
  <form id="kc-passwd-update-form" class="pms-form" action="${url.loginAction}" method="post" novalidate data-pms-submit="${msg('pmsSaving')}"
        data-pms-policy
        data-length="${passwordPolicies.length!-1}" data-max-length="${passwordPolicies.maxLength!-1}"
        data-upper="${passwordPolicies.upperCase!-1}" data-lower="${passwordPolicies.lowerCase!-1}"
        data-digits="${passwordPolicies.digits!-1}" data-special="${passwordPolicies.specialChars!-1}"
        data-username="${who}">
    <input type="text" name="username" value="${who}" autocomplete="username" hidden readonly tabindex="-1" aria-hidden="true">
    <div class="pms-field">
      <label class="pms-sr" for="password-new">${msg("passwordNew")}</label>
      <div class="pms-box">
        <input id="password-new" name="password-new" type="password" placeholder="${msg('passwordNew')}" autocomplete="new-password" autofocus required
               aria-describedby="pms-rules<#if messagesPerField.existsError('password')> input-error-password</#if>"
               <#if messagesPerField.existsError('password')>aria-invalid="true"</#if>>
        <button type="button" class="pms-eye" data-pms-toggle="password-new password-confirm" aria-controls="password-new" aria-pressed="false"
                aria-label="${msg('showPassword')}" data-label-show="${msg('showPassword')}" data-label-hide="${msg('hidePassword')}">
          <svg class="pms-eye-show" viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/></svg>
          <svg class="pms-eye-hide" viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path d="M3 3l18 18"/><path d="M10.6 5.1A10 10 0 0 1 12 5c6.5 0 10 7 10 7a17 17 0 0 1-3.2 4.2M6.6 6.6A17 17 0 0 0 2 12s3.5 7 10 7a9.7 9.7 0 0 0 5.4-1.6"/></svg>
        </button>
      </div>
      <p class="pms-caps" data-pms-caps="password-new" role="status" hidden>${msg("pmsCapsLock")}</p>
      <div class="pms-meter" aria-hidden="true"><i data-pms-meter></i></div>
      <ul class="pms-rules" id="pms-rules" aria-label="${msg('pmsRulesLabel')}">
        <#if (passwordPolicies.length!-1) gt 0><li data-rule="length">${msg("pmsRuleLength", passwordPolicies.length)}</li></#if>
        <#if (passwordPolicies.upperCase!-1) gt 0><li data-rule="upper">${msg("pmsRuleUpper")}</li></#if>
        <#if (passwordPolicies.lowerCase!-1) gt 0><li data-rule="lower">${msg("pmsRuleLower")}</li></#if>
        <#if (passwordPolicies.digits!-1) gt 0><li data-rule="digits">${msg("pmsRuleDigit")}</li></#if>
        <#if (passwordPolicies.specialChars!-1) gt 0><li data-rule="special">${msg("pmsRuleSymbol")}</li></#if>
        <#if who?has_content><li data-rule="username">${msg("pmsRuleUsername")}</li></#if>
        <li data-rule="common">${msg("pmsRuleCommon")}</li>
      </ul>
      <#if (passwordPolicies.maxLength!-1) gt 0><p class="pms-hint is-bad" data-pms-too-long role="status" hidden>${msg("pmsTooLong", passwordPolicies.maxLength)}</p></#if>
      <script src="${url.resourcesPath}/js/pms-common.js" defer></script>
      <#if messagesPerField.existsError('password')>
        <p class="pms-error" id="input-error-password" role="alert">${kcSanitize(messagesPerField.get('password'))?no_esc}</p>
      </#if>
    </div>

    <div class="pms-field">
      <label class="pms-sr" for="password-confirm">${msg("passwordConfirm")}</label>
      <div class="pms-box">
        <input id="password-confirm" name="password-confirm" type="password" placeholder="${msg('passwordConfirm')}" autocomplete="new-password" required
               aria-describedby="pms-match<#if messagesPerField.existsError('password-confirm')> input-error-password-confirm</#if>"
               <#if messagesPerField.existsError('password-confirm')>aria-invalid="true"</#if>>
      </div>
      <p class="pms-hint" id="pms-match" data-pms-match data-yes="${msg('pmsMatchYes')}" data-no="${msg('pmsMatchNo')}" aria-live="polite"></p>
      <#if messagesPerField.existsError('password-confirm')>
        <p class="pms-error" id="input-error-password-confirm" role="alert">${kcSanitize(messagesPerField.get('password-confirm'))?no_esc}</p>
      </#if>
    </div>

    <label class="pms-check">
      <input type="checkbox" id="logout-sessions" name="logout-sessions" value="on" checked>
      <span>${msg("logoutOtherSessions")}</span>
    </label>

    <div class="pms-actions">
      <button class="pms-btn pms-btn-primary" id="kc-submit" name="login" type="submit">${msg("pmsSavePassword")}</button>
      <#if isAppInitiatedAction??>
        <button class="pms-btn pms-btn-ghost" id="kc-cancel" name="cancel-aia" value="true" type="submit" formnovalidate>${msg("doCancel")}</button>
      </#if>
    </div>
  </form>
</#if>
</@layout.registrationLayout>
