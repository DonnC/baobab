<#-- A record printed from its form: each section's heading, its columns side by side, and every table in full. -->
<#list sections as section>
<#if section.step?has_content><h1 class="step">${section.step}</h1></#if>
<#if section.label?has_content><h2>${section.label}</h2></#if>
<div class="columns">
<#list section.columns as column>
  <div class="column">
  <#list column as field>
    <div class="field">
      <div class="label">${field.label}</div>
      <#if field.table??>
        <#if field.table.rows?has_content>
        <table class="rows<#if (field.table.columns?size > 7)> wide</#if>"><thead><tr><#list field.table.columns as c><th>${c.label}</th></#list></tr></thead>
        <tbody><#list field.table.rows as row><tr><#list field.table.columns as c><td>${row[c.fieldname]!""}</td></#list></tr></#list></tbody>
        <#if field.table.totals?has_content><tfoot><tr><#list field.table.columns as c><td><#if field.table.totals[c.fieldname]??>${field.table.totals[c.fieldname]}<#elseif c?index == 0>Total</#if></td></#list></tr></tfoot></#if></table>
        <#else><div class="value empty">None</div></#if>
      <#elseif field.html??><div class="value rich">${field.html?no_esc}</div>
      <#elseif field.code??><pre>${field.code}</pre>
      <#elseif field.image??><div class="value"><img src="${field.image}" alt="${field.label}"/></div>
      <#elseif field.color??><div class="value"><span class="swatch" style="background:${field.color}"></span>${field.value}</div>
      <#else><div class="value">${field.value!""}</div></#if>
    </div>
  </#list>
  </div>
</#list>
</div>
</#list>
