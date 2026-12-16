<#import "layout.ftlh" as layout>
<@layout.page title="Allow access">
<div class="head"><h1>Allow ${app.name}?</h1><p class="muted">It wants to use your ${layout.product} account</p></div>
<@layout.account><form method="post" action="${base}/sso/switch"><@layout.token/>
<input type="hidden" name="state" value="${state}"><button class="link" aria-label="Use another account">Change</button></form></@layout.account>
<#if scopes?has_content>
<h2>${app.name} will get</h2>
<ul>
<#list scopes as scope><li><@layout.icon name=scope.name/><span class="what">${scope.label}<#if scope.name == "api"> in ${layout.product}</#if></span></li></#list>
</ul>
</#if>
<div class="actions">
<form method="post" action="${base}/oauth2/authorize">
<input type="hidden" name="client_id" value="${app.client_id}">
<input type="hidden" name="state" value="${state}">
<button>Cancel</button>
</form>
<form method="post" action="${base}/oauth2/authorize">
<input type="hidden" name="client_id" value="${app.client_id}">
<input type="hidden" name="state" value="${state}">
<#list scopes as scope><input type="hidden" name="scope" value="${scope.name}"></#list>
<button class="primary">Allow</button>
</form>
</div>
</@layout.page>
