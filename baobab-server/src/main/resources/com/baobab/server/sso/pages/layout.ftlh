<#macro page title>
<#assign product = branding.productName!'Baobab'>
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>${title}<#if branding.productName?has_content> · ${branding.productName}</#if></title>
<#if branding.faviconUrl?has_content><link rel="icon" href="${branding.faviconUrl}"></#if>
<style nonce="${nonce}">
:root { --brand: ${branding.brandColor!'#16895A'}; --on-brand: ${branding.onBrandColor!'#ffffff'}; --accent: var(--brand); --text: #1c2024; --muted: #60646c; --line: #e0e1e6; --card: #fff; --page: #f4f5f7; --soft: #f4f5f7; --danger: #ce2c31; color-scheme: light dark; }
@media (prefers-color-scheme: dark) { :root { --accent: color-mix(in srgb, var(--brand) 60%, #fff); --text: #edeef0; --muted: #b0b4ba; --line: #363a3f; --card: #18191b; --page: #0e0f11; --soft: #212225; --danger: #ff9592; } }
* { box-sizing: border-box; }
body { margin: 0; min-height: 100vh; min-height: 100dvh; display: grid; place-items: center; padding: 32px 16px; color: var(--text); font: 16px/1.5 system-ui, sans-serif;
  background: var(--page) radial-gradient(60rem 32rem at 50% -8rem, color-mix(in srgb, var(--brand) 22%, transparent), transparent) center / cover no-repeat; }
<#if branding.signInBackgroundUrl?has_content>body { background-image: url("${branding.signInBackgroundUrl?no_esc}"); }</#if>
main { width: 100%; max-width: 420px; min-width: 0; background: var(--card); border: 1px solid var(--line); border-radius: 16px; padding: 36px 32px 32px; box-shadow: 0 1px 2px rgb(0 0 0 / .05), 0 16px 40px -16px rgb(0 0 0 / .18); overflow-wrap: anywhere; }
h1 { font-size: 24px; line-height: 1.25; letter-spacing: -.01em; margin: 0 0 6px; text-wrap: balance; }
p { margin: 0; }
svg { display: block; flex: none; }
.muted { color: var(--muted); font-size: 14px; }
.head { text-align: center; margin-bottom: 24px; }
.brand { display: flex; align-items: center; justify-content: center; gap: 12px; margin-bottom: 20px; color: var(--muted); }
.brand img { display: block; max-height: 48px; max-width: 200px; }
.tile { display: grid; place-items: center; flex: none; width: 48px; height: 48px; border-radius: 12px; background: var(--brand); color: var(--on-brand); font-size: 20px; font-weight: 600; overflow: hidden; }
.tile.app { background: color-mix(in srgb, var(--brand) 14%, var(--card)); color: var(--accent); }
.tile img { width: 100%; height: 100%; object-fit: contain; }
.tile.small { width: 40px; height: 40px; border-radius: 10px; font-size: 17px; }
.tile.round { width: 32px; height: 32px; border-radius: 50%; font-size: 14px; }
.account { display: flex; align-items: center; gap: 10px; padding: 8px 12px 8px 8px; margin-bottom: 20px; border-radius: 12px; background: var(--soft); font-size: 14px; }
.account .who { flex: 1; min-width: 0; }
label { display: block; font-size: 14px; font-weight: 500; margin-bottom: 16px; }
input { display: block; width: 100%; margin-top: 6px; padding: 11px 12px; font: inherit; font-size: 16px; font-weight: 400; color: inherit; background: var(--card); border: 1px solid var(--line); border-radius: 10px; }
input:focus-visible, button:focus-visible, a:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
button, a.button { display: block; text-align: center; text-decoration: none; font: inherit; font-weight: 600; cursor: pointer; border-radius: 10px; padding: 11px 16px; border: 1px solid var(--line); background: var(--card); color: inherit; }
button:hover, a.button:hover { background: var(--soft); }
button.primary, button.primary:hover { width: 100%; border-color: var(--brand); background: var(--brand); color: var(--on-brand); }
button.primary:hover { filter: brightness(.94); }
button.link, button.link:hover { border: 0; padding: 4px; background: none; font-size: 14px; font-weight: 500; color: var(--accent); }
button.link:hover { text-decoration: underline; }
button.remove { padding: 6px 12px; font-size: 14px; font-weight: 500; }
button.remove:hover { color: var(--danger); border-color: currentColor; }
.actions { display: flex; gap: 12px; } .actions form { flex: 1; } .actions button { width: 100%; }
.error { border-radius: 10px; padding: 10px 12px; margin-bottom: 16px; font-size: 14px; color: var(--danger); background: color-mix(in srgb, var(--danger) 10%, var(--card)); }
h2 { font-size: 14px; font-weight: 500; color: var(--muted); margin: 0 0 4px; }
ul { list-style: none; margin: 0 0 24px; padding: 0; }
li { display: flex; align-items: center; gap: 12px; padding: 12px 0; }
li + li { border-top: 1px solid var(--line); }
li svg { color: var(--accent); }
li .what { flex: 1; min-width: 0; } li strong { display: block; font-weight: 600; }
.empty { text-align: center; padding: 20px 0 8px; color: var(--muted); } .empty svg { margin: 0 auto 8px; }
footer { margin-top: 28px; font-size: 13px; color: var(--muted); display: flex; justify-content: center; gap: 20px; flex-wrap: wrap; } footer a { color: inherit; }
@media (max-width: 480px) { main { padding: 28px 20px 24px; } }
${branding.styles?no_esc}
</style>
</head>
<body>
<main>
<div class="brand">
<#if branding.logoUrl?has_content>
<picture><#if branding.logoDarkUrl?has_content><source srcset="${branding.logoDarkUrl}" media="(prefers-color-scheme: dark)"></#if><img src="${branding.logoUrl}" alt="${product}"></picture>
<#elseif product == 'Baobab'>
<svg width="48" height="48" viewBox="0 0 24 24" fill="none" role="img" aria-label="Baobab"><rect width="24" height="24" rx="6" fill="#0f172a"/><g transform="translate(3.7 5) scale(.68)" stroke="#34d399" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M13.02 5.23a4 4 0 1 0-4.14-1.42 4 4 0 0 0-4.22 5.06 4 4 0 0 0 1.25 7.13H20A4 4 0 0 0 16 11a4 4 0 0 0-2.98-5.77Z"/><path d="M12 16v5"/></g></svg>
<#else>
<span class="tile" role="img" aria-label="${product}">${branding.initial}</span>
</#if>
<#if app??><@icon name="link"/><@tile item=app/></#if>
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
<#macro tile item size=""><span class="tile app ${size}" aria-hidden="true"><#if item.logo?has_content><img src="${item.logo}" alt=""><#else>${item.initial}</#if></span></#macro>
<#macro account><div class="account"><span class="tile round" aria-hidden="true">${initial}</span><span class="who">${username}</span><#nested></div></#macro>
<#macro icon name size=20><svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><#switch name>
<#case "profile"><circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/><#break>
<#case "email"><rect x="3" y="5" width="18" height="14" rx="2"/><path d="m3 7 9 6 9-6"/><#break>
<#case "roles"><path d="M12 3 4 6v6c0 5 3.5 8 8 9 4.5-1 8-4 8-9V6l-8-3Z"/><path d="m9 12 2 2 4-4"/><#break>
<#case "api"><path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z"/><#break>
<#case "link"><path d="M7 8 3 12l4 4"/><path d="m17 8 4 4-4 4"/><path d="M3 12h18"/><#break>
<#case "apps"><rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/><#break>
</#switch></svg></#macro>
