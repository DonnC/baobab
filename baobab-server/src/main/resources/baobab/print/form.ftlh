<#-- A record printed from its form: each section's heading, its columns side by side, then its tables across the full width. -->
<#include "values.ftlh">
<#list sections as section>
<#if section.step?has_content><h1 class="step">${section.step}</h1></#if>
<#if section.label?has_content><h2>${section.label}</h2></#if>
<div class="columns">
<#list section.columns as column>
  <div class="column">
  <#list column as field>
    <#if !field.table??>
    <div class="field">
      <div class="label">${field.label}</div>
      <@value field/>
    </div>
    </#if>
  </#list>
  </div>
</#list>
</div>
<#list section.columns as column><#list column as field><#if field.table??>
<div class="field table-field">
  <div class="label">${field.label}</div>
  <@value field/>
</div>
</#if></#list></#list>
</#list>
