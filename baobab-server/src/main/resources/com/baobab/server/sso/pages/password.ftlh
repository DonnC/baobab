<#import "layout.ftlh" as layout>
<@layout.page title="New password">
<div class="head"><h1>Choose a new password</h1><p class="muted">${username}</p></div>
<@layout.problem/>
<form method="post" action="${base}/sso/password">
<@layout.token/>
<input type="hidden" name="username" value="${username}" autocomplete="username">
<label>Current password<input type="password" name="current" autocomplete="current-password" required autofocus></label>
<label>New password<input type="password" name="chosen" autocomplete="new-password" required></label>
<label>New password again<input type="password" name="repeated" autocomplete="new-password" required></label>
<button class="primary">Save</button>
</form>
</@layout.page>
