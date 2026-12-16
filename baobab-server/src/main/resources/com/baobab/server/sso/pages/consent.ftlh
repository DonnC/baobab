<#import "layout.ftlh" as layout>
<@layout.page title="Allow access">
<h1>Allow ${app.name}?</h1>
<p class="muted">Signed in as <strong>${username}</strong></p>
<p>${app.name} will see:</p>
<ul>
<#list scopes as scope><li>${scope.label}</li></#list>
</ul>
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
<form method="post" action="${base}/sso/switch">
<@layout.token/>
<input type="hidden" name="state" value="${state}">
<p class="muted"><br><button class="link">Use another account</button></p>
</form>
</@layout.page>
