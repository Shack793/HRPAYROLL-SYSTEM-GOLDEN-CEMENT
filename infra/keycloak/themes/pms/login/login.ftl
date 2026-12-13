<#--
  Sign in. Two fields (labelled for screen readers, with placeholders), show/hide on the password, a
  Caps Lock warning and a submit button that can't be pressed twice. Passkeys, when the realm allows
  them, are offered by the browser in the username field and by a button below the form.
-->
<#import "template.ftl" as layout>
<#import "passkeys.ftl" as passkeys>
<@layout.registrationLayout displayMessage=true displayInfo=false; section>
<#if section = "header">
    ${msg("loginAccountTitle")}
<#elseif section = "subtitle">
    ${msg("pmsLoginSubtitle")}
<#elseif section = "form">
  <#if realm.password>
    <#assign error = messagesPerField.existsError('username','password')>
    <form id="kc-form-login" class="pms-form" action="${url.loginAction}" method="post" novalidate data-pms-submit="${msg('pmsSigningIn')}">
      <#if !usernameHidden??>
        <div class="pms-field">
          <label class="pms-sr" for="username">${msg("usernameOrEmail")}</label>
          <div class="pms-box">
            <input id="username" name="username" type="text" value="${(login.username!'')}" placeholder="${msg('usernameOrEmail')}" autocapitalize="none" spellcheck="false"
                   autocomplete="${(enableWebAuthnConditionalUI?has_content)?then('username webauthn', 'username')}"
                   <#if !(login.username?has_content)>autofocus</#if> <#if error>aria-invalid="true" aria-describedby="pms-login-error"</#if> required>
          </div>
        </div>
      </#if>

      <div class="pms-field">
        <label class="pms-sr" for="password">${msg("password")}</label>
        <div class="pms-box">
          <input id="password" name="password" type="password" autocomplete="current-password" placeholder="${msg('password')}" required
                 <#if usernameHidden?? || login.username?has_content>autofocus</#if> <#if error>aria-invalid="true" aria-describedby="pms-login-error"</#if>>
          <button type="button" class="pms-eye" data-pms-toggle="password" aria-controls="password" aria-pressed="false"
                  aria-label="${msg('showPassword')}" data-label-show="${msg('showPassword')}" data-label-hide="${msg('hidePassword')}">
            <svg class="pms-eye-show" viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/></svg>
            <svg class="pms-eye-hide" viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path d="M3 3l18 18"/><path d="M10.6 5.1A10 10 0 0 1 12 5c6.5 0 10 7 10 7a17 17 0 0 1-3.2 4.2M6.6 6.6A17 17 0 0 0 2 12s3.5 7 10 7a9.7 9.7 0 0 0 5.4-1.6"/></svg>
          </button>
        </div>
        <p class="pms-caps" data-pms-caps="password" role="status" hidden>${msg("pmsCapsLock")}</p>
        <#if error><p class="pms-sr" id="pms-login-error">${kcSanitize(messagesPerField.getFirstError('username','password'))?no_esc}</p></#if>
      </div>

      <#if (realm.rememberMe && !usernameHidden??) || realm.resetPasswordAllowed>
        <div class="pms-row">
          <#if realm.rememberMe && !usernameHidden??>
            <label class="pms-check">
              <input type="checkbox" id="rememberMe" name="rememberMe" <#if login.rememberMe??>checked</#if>>
              <span>${msg("rememberMe")}</span>
            </label>
          <#else><span></span></#if>
          <#if realm.resetPasswordAllowed>
            <a class="pms-link" href="${url.loginResetCredentialsUrl}">${msg("doForgotPassword")}</a>
          </#if>
        </div>
      </#if>

      <input type="hidden" id="id-hidden-input" name="credentialId" <#if auth.selectedCredential?has_content>value="${auth.selectedCredential}"</#if>/>
      <button class="pms-btn pms-btn-primary" name="login" id="kc-login" type="submit">${msg("doLogIn")}</button>
    </form>

    <#if enableWebAuthnConditionalUI?has_content>
      <div class="pms-or"><span>${msg("pmsOr")}</span></div>
      <div class="pms-passkey"><@passkeys.conditionalUIData /></div>
    </#if>

    <#if !realm.resetPasswordAllowed>
      <p class="pms-help">${msg("pmsCantSignIn")}</p>
    </#if>
    <#if client?? && client.baseUrl?has_content>
      <p class="pms-help"><a class="pms-link" href="${client.baseUrl?remove_ending('/')}/register">${msg("pmsRegister")}</a></p>
    </#if>
  </#if>
</#if>
</@layout.registrationLayout>
