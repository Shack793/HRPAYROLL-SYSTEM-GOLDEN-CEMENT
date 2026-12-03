<#--
  Sign in. A remembered username shows as a chip with "Not you?"; the password field has show/hide,
  a Caps Lock warning and a submit button that can't be pressed twice. Passkeys, when the realm allows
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
    <#assign remembered = (login.rememberMe?? && login.username?has_content && !messagesPerField.existsError('username','password') && !usernameHidden??)>
    <#assign error = messagesPerField.existsError('username','password')>
    <form id="kc-form-login" class="pms-form" action="${url.loginAction}" method="post" novalidate data-pms-submit="${msg('pmsSigningIn')}">
      <#if !usernameHidden??>
        <#if remembered>
          <div class="pms-who pms-who-remembered" data-pms-remembered>
            <span class="pms-avatar" aria-hidden="true" data-initials="${login.username}"></span>
            <span class="pms-who-name"><span class="pms-who-label">${msg("pmsWelcomeBack")}</span><b>${login.username}</b></span>
            <button type="button" class="pms-link" data-pms-not-you>${msg("pmsNotYou")}</button>
          </div>
        </#if>
        <div class="pms-field" <#if remembered>hidden data-pms-username-field</#if>>
          <label for="username">${msg("usernameOrEmail")}</label>
          <div class="pms-box">
            <input id="username" name="username" type="text" value="${(login.username!'')}" autocapitalize="none" spellcheck="false"
                   autocomplete="${(enableWebAuthnConditionalUI?has_content)?then('username webauthn', 'username')}"
                   <#if !remembered && !(login.username?has_content)>autofocus</#if> <#if error>aria-invalid="true" aria-describedby="pms-login-error"</#if> required>
          </div>
        </div>
      </#if>

      <div class="pms-field">
        <div class="pms-label-row">
          <label for="password">${msg("password")}</label>
          <#if realm.resetPasswordAllowed>
            <a class="pms-link" href="${url.loginResetCredentialsUrl}">${msg("doForgotPassword")}</a>
          </#if>
        </div>
        <div class="pms-box">
          <input id="password" name="password" type="password" autocomplete="current-password" required
                 <#if remembered || usernameHidden?? || login.username?has_content>autofocus</#if> <#if error>aria-invalid="true" aria-describedby="pms-login-error"</#if>>
          <button type="button" class="pms-eye" data-pms-toggle="password" aria-controls="password" aria-pressed="false"
                  aria-label="${msg('showPassword')}" data-label-show="${msg('showPassword')}" data-label-hide="${msg('hidePassword')}">
            <svg class="pms-eye-show" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/></svg>
            <svg class="pms-eye-hide" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path d="M3 3l18 18"/><path d="M10.6 5.1A10 10 0 0 1 12 5c6.5 0 10 7 10 7a17 17 0 0 1-3.2 4.2M6.6 6.6A17 17 0 0 0 2 12s3.5 7 10 7a9.7 9.7 0 0 0 5.4-1.6"/></svg>
          </button>
        </div>
        <p class="pms-caps" data-pms-caps="password" role="status" hidden>${msg("pmsCapsLock")}</p>
        <#if error><p class="pms-sr" id="pms-login-error">${kcSanitize(messagesPerField.getFirstError('username','password'))?no_esc}</p></#if>
      </div>

      <#if realm.rememberMe && !usernameHidden??>
        <label class="pms-check">
          <input type="checkbox" id="rememberMe" name="rememberMe" <#if login.rememberMe??>checked</#if>>
          <span>${msg("rememberMe")}</span>
        </label>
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
  </#if>
  <#if client?? && client.baseUrl?has_content>
    <a class="pms-register" href="${client.baseUrl?remove_ending('/')}/register">
      <span class="pms-register-text"><b>${msg("pmsRegisterTitle")}</b><span>${msg("pmsRegisterBody")}</span></span>
      <span class="pms-register-go">${msg("pmsRegisterAction")}<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true"><path d="M5 12h14M13 6l6 6-6 6"/></svg></span>
    </a>
  </#if>
</#if>
</@layout.registrationLayout>
