<#macro page title>
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>${title}<#if branding.productName?has_content> · ${branding.productName}</#if></title>
<#if branding.faviconUrl?has_content><link rel="icon" href="${branding.faviconUrl}"></#if>
<style nonce="${nonce}">
:root { --brand: ${branding.brandColor!'#16895A'}; --text: #1c2024; --muted: #60646c; --line: #d9d9e0; --card: #fff; --page: #f4f5f7; color-scheme: light dark; }
@media (prefers-color-scheme: dark) { :root { --text: #edeef0; --muted: #b0b4ba; --line: #43484e; --card: #18191b; --page: #111113; } }
* { box-sizing: border-box; }
body { margin: 0; min-height: 100vh; display: grid; place-items: center; padding: 24px 16px; background: var(--page) center / cover no-repeat; color: var(--text); font: 16px/1.5 system-ui, sans-serif; }
<#if branding.signInBackgroundUrl?has_content>body { background-image: url("${branding.signInBackgroundUrl?url_path}"); }</#if>
main { width: 100%; max-width: 400px; background: var(--card); border: 1px solid var(--line); border-radius: 12px; padding: 32px; }
h1 { font-size: 22px; line-height: 1.3; margin: 0 0 8px; }
p { margin: 0 0 16px; }
.muted { color: var(--muted); font-size: 14px; }
.logos { display: flex; align-items: center; gap: 12px; margin-bottom: 20px; min-height: 40px; font-weight: 600; }
.logos img { max-height: 40px; max-width: 160px; }
label { display: block; font-size: 14px; font-weight: 500; margin-bottom: 16px; }
input { display: block; width: 100%; margin-top: 6px; padding: 10px 12px; font: inherit; color: inherit; background: transparent; border: 1px solid var(--line); border-radius: 8px; }
input:focus-visible, button:focus-visible, a:focus-visible { outline: 2px solid var(--brand); outline-offset: 2px; }
button { font: inherit; font-weight: 600; cursor: pointer; border-radius: 8px; padding: 10px 16px; border: 1px solid var(--line); background: transparent; color: inherit; }
button.primary { width: 100%; border-color: var(--brand); background: var(--brand); color: #fff; }
button.link { border: 0; padding: 0; font-weight: 500; color: inherit; text-decoration: underline; }
.actions { display: flex; gap: 12px; } .actions form { flex: 1; } .actions button { width: 100%; }
.error { border-left: 3px solid #ce2c31; padding: 8px 12px; margin-bottom: 16px; }
ul { list-style: none; margin: 0 0 20px; padding: 0; } li { padding: 10px 0; border-bottom: 1px solid var(--line); }
li.app { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
footer { margin-top: 24px; font-size: 13px; color: var(--muted); display: flex; gap: 16px; flex-wrap: wrap; } footer a { color: inherit; }
${branding.styles?no_esc}
</style>
</head>
<body>
<main>
<div class="logos">
<#if branding.logoUrl?has_content><img src="${branding.logoUrl}" alt="${branding.productName!''}"><#else><span>${branding.productName!'Baobab'}</span></#if>
<#if app?? && app.logo?has_content><span aria-hidden="true">+</span><img src="${app.logo}" alt="${app.name}"></#if>
</div>
<#nested>
<#if branding.termsUrl?has_content || branding.privacyUrl?has_content || branding.supportUrl?has_content>
<footer>
<#if branding.termsUrl?has_content><a href="${branding.termsUrl}">Terms</a></#if>
<#if branding.privacyUrl?has_content><a href="${branding.privacyUrl}">Privacy</a></#if>
<#if branding.supportUrl?has_content><a href="${branding.supportUrl}">Help</a></#if>
</footer>
</#if>
</main>
</body>
</html>
</#macro>
<#macro token><#if csrf??><input type="hidden" name="${csrf.name}" value="${csrf.value}"></#if></#macro>
<#macro problem><#if error?has_content><div class="error" role="alert">${error}</div></#if></#macro>
