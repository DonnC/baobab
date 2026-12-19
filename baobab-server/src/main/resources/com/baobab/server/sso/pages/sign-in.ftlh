<#import "layout.ftlh" as layout>
<@layout.page title="Sign in">
<div class="head"><h1>${branding.signInHeading!'Sign in'}</h1>
<#if branding.signInMessage?has_content><p class="muted">${branding.signInMessage}</p></#if>
<#if app??><p class="muted">to continue to <strong>${app.name}</strong></p></#if></div>
<@layout.problem/>
<form method="post" action="${base}/sso/login">
<@layout.token/>
<#if kept?has_content>
<input type="hidden" name="username" value="${username}">
<input type="hidden" name="kept" value="${kept}">
<input type="hidden" name="challenge" value="${challenge}">
<label>${challengeLabel}<input name="answer" autocomplete="one-time-code" required autofocus></label>
<#else>
<label>Email or username<input name="username" value="${username!''}" autocomplete="username" autocapitalize="none" spellcheck="false" required<#if !username?has_content> autofocus</#if>></label>
<label>Password<input type="password" name="password" autocomplete="current-password"<#if username?has_content> autofocus</#if>></label>
</#if>
<button class="primary">Sign in</button>
</form>
</@layout.page>
