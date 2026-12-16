<#import "layout.ftlh" as layout>
<@layout.page title="Your apps">
<h1>Your apps</h1>
<p class="muted">Signed in as <strong>${username}</strong></p>
<#if apps?has_content>
<ul>
<#list apps as item>
<li class="app"><span>${item.name}</span>
<form method="post" action="${base}/sso/apps/remove"><@layout.token/>
<input type="hidden" name="app" value="${item.client_id}"><button aria-label="Remove ${item.name}">Remove</button></form></li>
</#list>
</ul>
<#else>
<p>No app uses your account.</p>
</#if>
<form method="post" action="${base}/sso/logout"><@layout.token/><button>Sign out</button></form>
</@layout.page>
