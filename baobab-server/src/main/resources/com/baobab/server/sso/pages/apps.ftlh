<#import "layout.ftlh" as layout>
<@layout.page title="Your apps">
<div class="head"><h1>Your apps</h1><p class="muted">Apps you sign in to with this account</p></div>
<@layout.account><form method="post" action="${base}/sso/logout"><@layout.token/><button class="link">Sign out</button></form></@layout.account>
<#if apps?has_content>
<ul>
<#list apps as item>
<li><@layout.tile item=item size="small"/>
<div class="what"><strong>${item.name}</strong><#if item.scopes?has_content><span class="muted"><#list item.scopes as scope>${scope.label}<#if scope.name == "api"> in ${layout.product}</#if><#sep><br></#list></span></#if></div>
<form method="post" action="${base}/sso/apps/remove"><@layout.token/>
<input type="hidden" name="app" value="${item.client_id}"><button class="remove" aria-label="Remove ${item.name}">Remove</button></form></li>
</#list>
</ul>
<p class="muted">An app you remove asks again next time.</p>
<#else>
<div class="empty"><@layout.icon name="apps" size=32/><p>No app uses your account.</p></div>
</#if>
</@layout.page>
