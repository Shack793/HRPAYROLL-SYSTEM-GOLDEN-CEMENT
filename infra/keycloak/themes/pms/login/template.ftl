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
    <meta property="og:image" content="${pmsBase}/share/golden-cement-preview.jpg?v=20261128">
    <meta property="og:image:type" content="image/jpeg">
    <meta property="og:image:width" content="1200">
    <meta property="og:image:height" content="630">
    <meta property="og:image:alt" content="Golden Cement: Finance, Billing &amp; Sales">
    <meta name="twitter:card" content="summary_large_image">
    <meta name="twitter:title" content="Finance, Billing &amp; Sales · Golden Cement Ghana Ltd.">
    <meta name="twitter:description" content="${pmsShareText}">
    <meta name="twitter:image" content="${pmsBase}/share/golden-cement-preview.jpg?v=20261128">
    </#if>
    <link rel="icon" href="${url.resourcesPath}/img/mark.svg" type="image/svg+xml">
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
        <svg class="pms-wordmark" viewBox="-30.2 13.8 288.0 158.3" role="img" aria-label="Golden Cement Ghana Ltd.">
          <defs><linearGradient id="pms-gold" x1="0" y1="0" x2="0" y2="1"><stop offset="0" class="pms-gold-1"/><stop offset=".55" class="pms-gold-2"/><stop offset="1" class="pms-gold-3"/></linearGradient></defs>
          <path fill="url(#pms-gold)" d="M8.2 137.6Q2.3 137.6 -1.15 135.4Q-4.6 133.2 -4.6 129.8Q-4.6 126.6 -2.2 123.8Q0.2 121 4.05 118.75Q7.9 116.5 12.45 114.75Q17 113 21.35 111.85Q25.7 110.7 29 110.3Q32.1 109.8 35.85 109.5Q39.6 109.2 43.45 108.95Q47.3 108.7 50.4 108.7Q54.1 102.4 56.45 96.8Q58.8 91.2 60.6 83.9L61 82.3Q59.1 84.1 55.65 86.65Q52.2 89.2 47.65 91.75Q43.1 94.3 37.95 96Q32.8 97.7 27.4 97.7Q20.3 97.7 15.15 94.3Q10 90.9 7.25 84.85Q4.5 78.8 4.5 70.9Q4.5 66.2 5.7 60.85Q6.9 55.5 9.6 49.9Q6.5 46.7 4.75 42.8Q3 38.9 3 34.8Q3 31.2 4.5 27.65Q6 24.1 9.2 20.8Q10.1 19.8 10.9 19.8Q11.3 19.8 11.3 20.2Q11.3 20.8 10.6 21.6Q8.3 24.4 7.2 27.5Q6.1 30.6 6.1 33.7Q6.1 37.2 7.45 40.6Q8.8 44 11.3 46.9Q13.9 41.4 18.45 36.2Q23 31 29.1 26.85Q35.2 22.7 42.4 20.25Q49.6 17.8 57.4 17.8Q67.8 17.8 73.85 22.3Q79.9 26.8 79.9 35.9Q79.9 40.2 77.55 44.5Q75.2 48.8 70.45 52.4Q65.7 56 58.65 58.2Q51.6 60.4 42.3 60.6Q35 60.7 27.9 58.75Q20.8 56.8 15.9 53.6Q13.4 58.9 12.25 63.95Q11.1 69 11.1 73.4Q11.1 83.5 16.05 88.8Q21 94.1 29.3 94.1Q33.8 94.1 38.35 92.75Q42.9 91.4 46.8 89.2Q50.7 87 53.45 84.55Q56.2 82.1 57.1 80Q59.4 74.8 61.65 72.75Q63.9 70.7 65.7 70.7Q67.2 70.7 68.25 72.05Q69.3 73.4 69 75.7Q68 84 64.45 91.8Q60.9 99.6 55.3 108.7Q62.1 108.8 67.55 109.45Q73 110.1 77.4 111.2Q78.6 111.5 79.05 111.95Q79.5 112.4 79.5 112.7Q79.5 113.4 78.3 113.4Q77.7 113.4 76.6 113.1Q74.3 112.5 70.5 112.05Q66.7 111.6 62.35 111.4Q58 111.2 54 111.2Q49.8 117.2 44.05 122.05Q38.3 126.9 31.85 130.4Q25.4 133.9 19.25 135.75Q13.1 137.6 8.2 137.6ZM39.6 57.6Q46.4 57.6 52.8 55.8Q59.2 54 64.3 50.8Q69.4 47.6 72.45 43.35Q75.5 39.1 75.5 34.3Q75.5 29.9 73.05 26.75Q70.6 23.6 66.8 21.9Q63 20.2 58.7 20.2Q51.9 20.2 45.7 22.8Q39.5 25.4 34.2 29.75Q28.9 34.1 24.55 39.6Q20.2 45.1 17.2 50.9Q21.3 54 27.15 55.8Q33 57.6 39.6 57.6ZM8 135Q11.9 135 17.2 133.45Q22.5 131.9 28.3 128.9Q34.1 125.9 39.45 121.5Q44.8 117.1 48.8 111.4Q44 111.5 39.35 111.85Q34.7 112.2 30.1 113Q27.6 113.4 23.95 114.5Q20.3 115.6 16.4 117.3Q12.5 119 9.05 121.1Q5.6 123.2 3.45 125.6Q1.3 128 1.3 130.5Q1.3 132.3 2.85 133.65Q4.4 135 8 135Z M82.1 100Q78 100 76.05 97.05Q74.1 94.1 74.1 89.9Q74.1 86 75.6 81.8Q77.2 77.2 80.05 73.4Q82.9 69.6 86.35 67.25Q89.8 64.9 93.2 64.9Q97.3 64.9 99.25 67.7Q101.2 70.5 101.2 74.8Q101.2 77.8 100.2 81.1Q99.2 84.4 97.5 87.6Q98.8 88.9 101.2 88.9Q104 88.9 106 87.1Q108 85.3 109.9 80.7Q111.1 80.7 111.1 81.6Q109.2 86.2 106.75 88.35Q104.3 90.5 100.5 90.4Q98.2 90.4 96.7 89.1Q93.9 93.7 90.05 96.85Q86.2 100 82.1 100ZM83.5 97.8Q85.8 97.8 88.1 95.85Q90.4 93.9 92.3 91.4Q94.2 88.9 95 87.1Q93.4 84.2 93.15 82.75Q92.9 81.3 92.9 80.6Q92.9 78.7 93.9 77.7Q94.9 76.7 95.9 76.7Q97.3 76.7 98.3 77.9Q98.5 76.8 98.6 75.85Q98.7 74.9 98.7 74Q98.7 71.4 97.75 69.75Q96.8 68.1 94.8 68.1Q92.7 68.1 90.4 69.9Q88.1 71.7 86.05 74.7Q84 77.7 82.5 81.4Q81.2 84.5 80.5 87.25Q79.8 90 79.8 92.3Q79.8 94.8 80.7 96.3Q81.6 97.8 83.5 97.8Z M114.6 100.3Q110.9 100.3 109.15 98.05Q107.4 95.8 107.4 92.7Q107.4 89.5 108.3 86.1Q109.2 82.7 109.9 80.4Q111.5 74.8 113.95 68.45Q116.4 62.1 119.35 55.95Q122.3 49.8 125.2 44.9Q127.5 41 130.15 39.05Q132.8 37.1 134.8 37.1Q136.4 37.1 137.35 38.25Q138.3 39.4 138.3 41.7Q138.3 43.3 137.75 45.5Q137.2 47.7 135.9 50.5Q132.4 58.3 127.55 66.1Q122.7 73.9 115.3 80.7Q114.1 83.5 113.3 86.7Q112.5 89.9 112.5 91.9Q112.5 98.1 116.7 98.1Q119.9 98.1 123.8 93.45Q127.7 88.8 131.2 80.7Q131.6 80.7 132 80.85Q132.4 81 132.4 81.6Q131.3 84.3 129.65 87.55Q128 90.8 125.85 93.7Q123.7 96.6 120.9 98.45Q118.1 100.3 114.6 100.3ZM116.1 77.5Q119.7 73.8 123.1 68.95Q126.5 64.1 129.45 58.85Q132.4 53.6 134.4 48.9Q135.1 47.4 135.55 45.6Q136 43.8 136 42.6Q136 41.2 135.3 41.2Q134.9 41.2 134.1 41.95Q133.3 42.7 132 44.5Q130.1 47 127.85 51.3Q125.6 55.6 123.3 60.5Q121 65.4 119.1 69.95Q117.2 74.5 116.1 77.5Z M154.1 100Q150.7 100 149.1 97.7Q147.5 95.4 147.5 92.3Q147.5 91.4 147.6 90.45Q147.7 89.5 148 88.5Q146.6 90.7 144.75 93.35Q142.9 96 140.55 97.95Q138.2 99.9 135.3 99.9Q134 99.9 132.35 99.3Q130.7 98.7 129.45 97Q128.2 95.3 128.2 92Q128.2 87.7 130.1 82.9Q132 78.1 135.3 73.85Q138.6 69.6 142.8 66.95Q147 64.3 151.5 64.3Q155.1 64.3 158.3 66.2Q159.8 63.4 161.5 59.95Q163.2 56.5 164.9 53.1Q166.6 49.7 167.9 46.85Q169.2 44 169.9 42.5Q171.4 39 172.75 38.05Q174.1 37.1 176 37.1Q177.1 37.1 178.45 37.35Q179.8 37.6 181.1 37.5Q180.6 38 178.8 40.8Q177 43.6 174.4 48.05Q171.8 52.5 168.85 57.8Q165.9 63.1 163.05 68.65Q160.2 74.2 157.8 79.3Q155.4 84.4 154 88.3Q152.6 92.2 152.6 94.2Q152.6 95.5 153.2 96.45Q153.8 97.4 155.2 97.4Q157.1 97.4 159.1 95.5Q161.1 93.6 162.95 90.75Q164.8 87.9 166.25 85.15Q167.7 82.4 168.4 80.7Q169.6 80.7 169.6 81.6Q168.7 83.7 167.2 86.8Q165.7 89.9 163.7 92.9Q161.7 95.9 159.25 97.95Q156.8 100 154.1 100ZM136 97Q137.4 97 139.5 95.45Q141.6 93.9 144 90.5Q146.8 86.5 150.4 80.5Q154 74.5 157.5 67.8Q156.8 67.2 156 66.9Q155.2 66.6 153.8 66.6Q151.5 66.6 148.75 68.55Q146 70.5 143.25 73.6Q140.5 76.7 138.25 80.3Q136 83.9 134.65 87.25Q133.3 90.6 133.3 93Q133.3 97 136 97Z M175.6 100.4Q171.9 100.4 168.95 98Q166 95.6 166 90.7Q166 86.2 168.2 81.05Q170.4 75.9 173.8 72Q176.7 68.6 180.3 66.4Q183.9 64.2 187.1 64.2Q189.3 64.2 190.9 65.4Q192.6 66.7 192.6 69.1Q192.6 71.6 190.7 74.6Q188.8 77.6 185.3 80.2Q183.8 81.3 181.5 82.3Q179.2 83.3 176.9 83.95Q174.6 84.6 173.1 84.6Q172.6 85.8 172.15 87.8Q171.7 89.8 171.7 91.9Q171.7 94.4 172.7 96.4Q173.7 98.4 176.4 98.4Q179.9 98.4 183.6 96Q187.3 93.6 190.65 90.05Q194 86.5 196.2 83Q197.4 80.4 198.7 77.85Q200 75.3 201.3 72.8Q203.3 69.2 204.7 67.75Q206.1 66.3 208.4 66.3Q209.2 66.3 210.1 66.55Q211 66.8 211.9 66.8Q212.5 66.8 212.8 66.7Q211.4 67.5 209.15 70.65Q206.9 73.8 204.6 77.9Q202.3 82 200.5 85.6Q202.4 83.3 204.5 81Q206.6 78.7 209.1 76.6Q211.5 74.5 214.85 72.25Q218.2 70 221.4 68.5Q224.6 67 226.5 67Q227.2 67 227.5 67.1Q227.5 67.1 226.4 69.05Q225.3 71 223.65 74.15Q222 77.3 220.3 80.85Q218.6 84.4 217.25 87.65Q215.9 90.9 215.5 93.1Q215.2 94.4 215.2 95.5Q215.2 97.1 215.8 97.6Q216.4 98.1 217.1 98.1Q219 98.1 221 96.4Q223 94.7 224.85 92Q226.7 89.3 228.3 86.3Q229.9 83.3 231 80.7Q232.2 80.7 232.2 81.6Q231.1 84.3 229.45 87.55Q227.8 90.8 225.75 93.75Q223.7 96.7 221.2 98.6Q218.7 100.5 215.8 100.5Q213.8 100.5 211.65 99.1Q209.5 97.7 209.5 93.9Q209.5 92.8 209.7 91.55Q209.9 90.3 210.4 88.8Q211.2 86.8 212.3 84.5Q213.4 82.2 215.9 78.2Q216.6 77.1 216.75 76.5Q216.9 75.9 216.9 75.5Q216.9 74.3 215.8 74.3Q214.9 74.3 213.15 75.3Q211.4 76.3 208.8 78.8Q206.3 81.2 202.85 85.6Q199.4 90 194.9 98.6Q194.2 99.9 193.35 100Q192.5 100.1 191 100.2Q190 100.3 189.1 100.4Q188.2 100.5 187.6 100.9Q188.8 98.5 189.95 96.1Q191.1 93.7 192.2 91.4Q188.8 95.1 184.5 97.75Q180.2 100.4 175.6 100.4ZM173.8 82.8Q175.2 82.8 178.5 81.75Q181.8 80.7 184.5 78.4Q187.1 76.1 188.5 73.35Q189.9 70.6 189.9 68.7Q189.9 66.5 188.3 66.5Q187.1 66.5 185 68.1Q182.9 69.7 179.8 73.5Q177.9 75.9 176.2 78.7Q174.5 81.5 173.8 82.8Z"/>
          <path fill="currentColor" d="M54.5 160.3 54.57 164.48Q53.98 165.45 53.03 166.23Q52.08 167.02 50.72 167.48Q49.37 167.95 47.54 167.95Q44.64 167.92 42.43 166.83Q40.23 165.73 39.02 163.69Q37.81 161.66 37.81 158.82Q37.81 156.05 39 154.01Q40.2 151.97 42.4 150.86Q44.61 149.75 47.64 149.75Q49.59 149.75 51.14 150.18Q52.69 150.61 53.77 151.23L53.96 155.26H53.74Q53.11 152.88 51.52 151.79Q49.93 150.7 47.81 150.7Q45.75 150.7 44.26 151.69Q42.77 152.69 41.96 154.49Q41.15 156.3 41.15 158.78Q41.15 161.26 41.94 163.09Q42.73 164.92 44.17 165.93Q45.6 166.95 47.54 167Q49.42 167 50.8 166.36Q52.19 165.72 53.07 164.25Q53.96 162.78 54.3 160.3Z M70.5 150.1V167.6H67.46V150.1ZM77.15 166.62 77.55 167.6H70.42V166.62ZM76.17 158.5V159.45H70.42V158.5ZM77.35 150.1V151.08H70.42V150.1ZM78.87 162.84 77.63 167.6H72.97L73.87 166.62Q75.14 166.62 76.06 166.16Q76.98 165.7 77.61 164.84Q78.23 163.98 78.63 162.84ZM76.17 159.4V161.56H75.92V161.28Q75.92 160.51 75.4 159.99Q74.89 159.46 74.11 159.45V159.4ZM76.17 156.39V158.55H74.11V158.5Q74.89 158.47 75.41 157.94Q75.93 157.41 75.92 156.64V156.39ZM77.35 151V153.61H77.1V153.26Q77.1 152.3 76.5 151.69Q75.9 151.08 74.91 151.05V151ZM77.35 149.65V150.38L74.3 150.1Q74.85 150.1 75.46 150.02Q76.07 149.95 76.6 149.85Q77.12 149.75 77.35 149.65ZM67.53 165.78V167.6H65.53V167.35Q65.53 167.35 65.69 167.35Q65.86 167.35 65.86 167.35Q66.51 167.35 66.97 166.89Q67.43 166.42 67.46 165.78ZM67.53 151.92H67.46Q67.44 151.28 66.97 150.81Q66.5 150.35 65.86 150.35Q65.86 150.35 65.7 150.35Q65.54 150.35 65.54 150.35L65.53 150.1H67.53Z M107.33 149.75 107.53 152.12 100.49 165.36Q100.49 165.36 100.26 165.79Q100.04 166.23 99.82 166.85Q99.59 167.47 99.56 168.05H99.32L98.54 166.07ZM90.9 165.78V167.6H88.13V167.35Q88.15 167.35 88.34 167.35Q88.53 167.35 88.53 167.35Q89.2 167.35 89.73 166.94Q90.25 166.53 90.35 165.78ZM91.88 166.17Q91.88 166.2 91.88 166.22Q91.88 166.25 91.88 166.3Q91.88 166.7 92.17 167.04Q92.46 167.38 92.86 167.38H93.24V167.6H91.71V166.17ZM92.36 149.75H92.6L93.35 151.91L91.74 167.6H90.13ZM92.6 149.75 100.45 163.89 99.32 168.05 92.01 154.63ZM107.56 149.75 109.86 167.6H106.53L105.23 154.89L107.33 149.75ZM109.09 165.78H109.62Q109.75 166.53 110.27 166.94Q110.79 167.35 111.45 167.35Q111.45 167.35 111.64 167.35Q111.84 167.35 111.85 167.35V167.6H109.09ZM106.39 166.17H106.56V167.6H105.03V167.38H105.41Q105.83 167.38 106.11 167.04Q106.39 166.7 106.39 166.3Q106.39 166.25 106.39 166.22Q106.39 166.2 106.39 166.17Z M126.47 150.1V167.6H123.43V150.1ZM133.12 166.62 133.53 167.6H126.4V166.62ZM132.15 158.5V159.45H126.4V158.5ZM133.32 150.1V151.08H126.4V150.1ZM134.85 162.84 133.6 167.6H128.94L129.84 166.62Q131.12 166.62 132.04 166.16Q132.96 165.7 133.58 164.84Q134.21 163.98 134.6 162.84ZM132.15 159.4V161.56H131.9V161.28Q131.9 160.51 131.38 159.99Q130.86 159.46 130.09 159.45V159.4ZM132.15 156.39V158.55H130.09V158.5Q130.86 158.47 131.38 157.94Q131.91 157.41 131.9 156.64V156.39ZM133.32 151V153.61H133.07V153.26Q133.07 152.3 132.48 151.69Q131.88 151.08 130.89 151.05V151ZM133.32 149.65V150.38L130.27 150.1Q130.82 150.1 131.44 150.02Q132.05 149.95 132.57 149.85Q133.1 149.75 133.32 149.65ZM123.51 165.78V167.6H121.51V167.35Q121.51 167.35 121.67 167.35Q121.83 167.35 121.83 167.35Q122.48 167.35 122.94 166.89Q123.41 166.42 123.43 165.78ZM123.51 151.92H123.43Q123.42 151.28 122.95 150.81Q122.48 150.35 121.83 150.35Q121.83 150.35 121.67 150.35Q121.52 150.35 121.52 150.35L121.51 150.1H123.51Z M146.84 149.72 162.32 165.02 162.58 167.95 147.11 152.68ZM146.93 165.82V167.6H144.86V167.35Q144.86 167.35 145.08 167.35Q145.31 167.35 145.33 167.35Q145.96 167.35 146.41 166.9Q146.86 166.45 146.86 165.82ZM149.62 165.82Q149.62 166.45 150.07 166.9Q150.52 167.35 151.15 167.35Q151.17 167.35 151.4 167.35Q151.62 167.35 151.62 167.35V167.6H149.55V165.82ZM146.84 149.72 149.6 152.74 149.62 167.6H146.86V152.85Q146.86 151.49 146.72 150.61Q146.59 149.72 146.59 149.72ZM162.54 150.1V164.75Q162.54 165.64 162.61 166.37Q162.67 167.11 162.74 167.53Q162.81 167.95 162.81 167.95H162.58L159.8 164.81V150.1ZM164.54 150.1V150.35Q164.54 150.35 164.32 150.35Q164.09 150.35 164.09 150.35Q163.47 150.35 163.02 150.79Q162.57 151.22 162.54 151.88H162.47V150.1ZM157.77 150.1H159.85V151.88H159.8Q159.77 151.22 159.33 150.79Q158.9 150.35 158.25 150.35Q158.25 150.35 158.02 150.35Q157.8 150.35 157.77 150.35Z M183.57 150.17V167.6H180.53V150.17ZM189.79 150.07V151.03H174.31V150.07ZM189.79 150.95V153.58L189.54 153.56V153.24Q189.54 152.26 188.94 151.65Q188.34 151.05 187.36 151.03V150.95ZM189.79 149.62V150.35L186.74 150.07Q187.29 150.07 187.91 150Q188.52 149.92 189.04 149.82Q189.57 149.72 189.79 149.62ZM180.61 165.78V167.6H178.61V167.35Q178.61 167.35 178.77 167.35Q178.93 167.35 178.93 167.35Q179.58 167.35 180.04 166.89Q180.51 166.42 180.53 165.78ZM183.5 165.78H183.57Q183.6 166.42 184.06 166.89Q184.52 167.35 185.17 167.35Q185.17 167.35 185.33 167.35Q185.5 167.35 185.5 167.35V167.6H183.5ZM176.74 150.95V151.03Q175.75 151.05 175.15 151.65Q174.56 152.26 174.56 153.24V153.56L174.31 153.58V150.95ZM174.31 149.62Q174.56 149.72 175.07 149.82Q175.58 149.92 176.21 150Q176.83 150.07 177.36 150.07L174.31 150.35Z"/>
          <path class="pms-gold-rule" d="M-24.2 158.8H23.8M203.8 158.8H251.8"/>
        </svg>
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
