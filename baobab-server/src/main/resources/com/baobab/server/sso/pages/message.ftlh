<#import "layout.ftlh" as layout>
<@layout.page title=title>
<div class="head"><h1>${title}</h1><p class="muted">${text}</p></div>
<#if signInAgain??><a class="button" href="${base}/sso/login">Sign in again</a></#if>
</@layout.page>
