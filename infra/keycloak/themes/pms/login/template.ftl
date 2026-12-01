<#--
  Cement PMS sign-in layout. Every Keycloak page (sign-in, second factor, new password, errors) renders
  inside this shell: the plant scene on wide screens, a compact brand band on tablets and phones, and
  one card for the form. Keycloak still owns every credential check; only the presentation is ours.
-->
<#import "field.ftl" as field>
<#import "footer.ftl" as loginFooter>
<#import "theme-resources.ftl" as themeResourceTags>
<#macro registrationLayout bodyClass="" displayInfo=false displayMessage=true displayRequiredFields=false>
<!DOCTYPE html>
<html class="${properties.kcHtmlClass!}" lang="${lang}"<#if realm.internationalizationEnabled> dir="${(locale.rtl)?then('rtl','ltr')}"</#if>>
<head>
    <meta charset="utf-8">
    <meta name="color-scheme" content="light${darkMode?then(' dark', '')}">
    <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
    <meta name="robots" content="noindex, nofollow">
    <meta name="theme-color" content="#153a2b">
    <title>${msg("pmsPageTitle")}</title>
    <#-- Link previews (WhatsApp, Teams, Slack, LinkedIn, X) for links that land on sign-in. The image is
         served by the web app, whose address Keycloak knows as the client's base URL. -->
    <#assign pmsShareText = "Golden Cement Ghana Ltd.'s Finance, Billing & Sales system: distributors order cement by the truckload, sales approves, trucks load and invoices follow.">
    <meta name="description" content="${pmsShareText}">
    <#if client?? && client.baseUrl?has_content>
    <#assign pmsBase = client.baseUrl?remove_ending("/")>
    <meta property="og:type" content="website">
    <meta property="og:site_name" content="Golden Cement Ghana Ltd.">
    <meta property="og:locale" content="en_GH">
    <meta property="og:title" content="Finance, Billing &amp; Sales · Golden Cement Ghana Ltd.">
    <meta property="og:description" content="${pmsShareText}">
    <meta property="og:url" content="${pmsBase}/">
    <meta property="og:image" content="${pmsBase}/share/golden-cement-preview.jpg?v=20261130">
    <meta property="og:image:type" content="image/jpeg">
    <meta property="og:image:width" content="1200">
    <meta property="og:image:height" content="630">
    <meta property="og:image:alt" content="Golden Cement: Finance, Billing &amp; Sales">
    <meta name="twitter:card" content="summary_large_image">
    <meta name="twitter:title" content="Finance, Billing &amp; Sales · Golden Cement Ghana Ltd.">
    <meta name="twitter:description" content="${pmsShareText}">
    <meta name="twitter:image" content="${pmsBase}/share/golden-cement-preview.jpg?v=20261130">
    </#if>
    <link rel="icon" href="${url.resourcesPath}/img/favicon.png" type="image/png">
    <link rel="apple-touch-icon" href="${url.resourcesPath}/img/favicon.png">
    <link rel="preload" href="${url.resourcesPath}/fonts/Geist-Variable.woff2" as="font" type="font/woff2" crossorigin>
    <#if properties.stylesCommon?has_content>
        <#list properties.stylesCommon?split(' ') as style>
            <link href="${url.resourcesCommonPath}/${style}" rel="stylesheet" />
        </#list>
    </#if>
    <#if properties.styles?has_content>
        <#list properties.styles?split(' ') as style>
            <link href="${url.resourcesPath}/${style}" rel="stylesheet" />
        </#list>
    </#if>
    <script type="importmap">
        {
            "imports": {
                "rfc4648": "${url.resourcesCommonPath}/vendor/rfc4648/rfc4648.js"
            }
        }
    </script>
    <#if darkMode>
      <script type="module" async blocking="render">
          <#outputformat "JavaScript">
          const DARK_MODE_CLASS = ${properties.kcDarkModeClass?c};
          const mediaQuery = window.matchMedia("(prefers-color-scheme: dark)");
          const update = (on) => document.documentElement.classList.toggle(DARK_MODE_CLASS, on);
          update(mediaQuery.matches);
          mediaQuery.addEventListener("change", (event) => update(event.matches));
          </#outputformat>
      </script>
    </#if>
    <#if properties.scripts?has_content>
        <#list properties.scripts?split(' ') as script>
            <script src="${url.resourcesPath}/${script}" type="text/javascript" defer></script>
        </#list>
    </#if>
    <#if scripts??>
        <#list scripts as script>
            <script src="${script}" type="text/javascript"></script>
        </#list>
    </#if>
    <script type="module" src="${url.resourcesPath}/js/passwordVisibility.js"></script>
    <script type="module">
        <#outputformat "JavaScript">
        import { startSessionPolling } from ${(url.resourcesPath + "/js/authChecker.js")?c};
        startSessionPolling(${url.ssoLoginInOtherTabsUrl?c});
        </#outputformat>
    </script>
    <script type="module">
        document.addEventListener("click", (event) => {
            const link = event.target.closest("a[data-once-link]");
            if (!link) return;
            if (link.getAttribute("aria-disabled") === "true") { event.preventDefault(); return; }
            link.setAttribute("role", "link");
            link.setAttribute("aria-disabled", "true");
        });
    </script>
    <#if authenticationSession??>
        <script type="module">
            <#outputformat "JavaScript">
            import { checkAuthSession } from ${(url.resourcesPath + "/js/authChecker.js")?c};
            checkAuthSession(${authenticationSession.authSessionIdHash?c});
            </#outputformat>
        </script>
    </#if>
</head>

<body id="keycloak-bg" class="pms ${bodyClass}" data-page-id="login-${pageId}" data-scene="${url.resourcesPath}/operations/index.html">
<div class="pms-page">
  <aside class="pms-scene" aria-label="${msg('pmsSceneLabel')}"></aside>

  <div class="pms-band" aria-hidden="true">
    <span class="pms-band-tag">${msg("pmsBandTag")}</span>
    <p class="pms-band-title">${msg("pmsHeadlineA")} <span>${msg("pmsHeadlineB")}</span></p>
    <p class="pms-band-note">${msg("pmsHeadlineNote")}</p>
  </div>

  <main class="pms-main">
    <div class="pms-card">
      <header class="pms-brand">
        <img class="pms-logo" src="${url.resourcesPath}/img/golden-cement-logo.webp" width="792" height="709" alt="Golden Cement Ghana Ltd.">
        <span class="pms-brand-rule" aria-hidden="true"></span>
        <span class="pms-brand-product">${msg("pmsProduct")}</span>
      </header>

      <div class="pms-heading">
        <h1 id="kc-page-title"><#nested "header"></h1>
        <#-- Keycloak's own pages print an HTML comment in every section; only real text counts as a subtitle. -->
        <#assign subtitle><#nested "subtitle"></#assign>
        <#assign subtitleText = subtitle?markup_string?replace("<!--[\\s\\S]*?-->", "", "r")?trim>
        <#if subtitleText?has_content><p class="pms-sub">${subtitleText?no_esc}</p></#if>
      </div>

      <#if auth?has_content && auth.showUsername() && !auth.showResetCredentials()>
        <div class="pms-who" id="kc-username">
          <span class="pms-avatar" aria-hidden="true" data-initials="${auth.attemptedUsername}"></span>
          <span class="pms-who-name"><span class="pms-who-label">${msg("pmsSigningInAs")}</span><b id="kc-attempted-username">${auth.attemptedUsername}</b></span>
          <a id="reset-login" class="pms-link" href="${url.loginRestartFlowUrl}">${msg("pmsNotYou")}</a>
        </div>
        <#nested "show-username">
      </#if>

      <#if displayMessage && message?has_content && (message.type != 'warning' || !isAppInitiatedAction??)>
        <div class="pms-alert pms-alert-${message.type}" role="${(message.type = 'error')?then('alert', 'status')}">
          <span class="pms-alert-icon" aria-hidden="true"></span>
          <div><span class="kc-feedback-text">${kcSanitize(message.summary)?no_esc}</span>
            <#if message.type = 'error' && pageId == 'login'><span class="pms-alert-more">${msg("pmsLoginErrorHelp")}</span></#if>
          </div>
        </div>
      </#if>

      <#nested "form">

      <#if auth?has_content && auth.showTryAnotherWayLink()>
        <form id="kc-select-try-another-way-form" action="${url.loginAction}" method="post" novalidate="novalidate">
          <input type="hidden" name="tryAnotherWay" value="on"/>
          <button type="submit" id="try-another-way" class="pms-btn pms-btn-ghost">${msg("doTryAnotherWay")}</button>
        </form>
      </#if>

      <#nested "socialProviders">

      <#if displayInfo>
        <div id="kc-info" class="pms-info"><div id="kc-info-wrapper"><#nested "info"></div></div>
      </#if>

      <@loginFooter.content/>
    </div>
    <footer class="pms-foot">
      <span>${msg("pmsFootSecure")}</span>
      <span aria-hidden="true">·</span>
      <span>${msg("pmsFootHelp")}</span>
      <#if pageId == "login" && client?? && client.baseUrl?has_content>
        <span aria-hidden="true">·</span>
        <a href="${client.baseUrl?remove_ending('/')}/register">${msg("pmsRegister")}</a>
      </#if>
      <#if properties.pmsPrivacyUrl?has_content || (client?? && client.baseUrl?has_content)>
        <span aria-hidden="true">·</span>
        <a href="${(properties.pmsPrivacyUrl?has_content)?then(properties.pmsPrivacyUrl, (client.baseUrl!'')?remove_ending('/') + '/privacy')}">${msg("pmsPrivacy")}</a>
      </#if>
    </footer>
  </main>
</div>
</body>
</html>
</#macro>
