<#-- How one printed field's value looks, shared by the form printout and designs. -->
<#macro tableRows table columns=table.columns totals=true>
  <#if table.rows?has_content>
  <table class="rows<#if (columns?size > 7)> wide</#if>"><thead><tr><#list columns as c><th>${c.label}</th></#list></tr></thead>
  <tbody><#list table.rows as row><tr><#list columns as c><td>${row[c.fieldname]!""}</td></#list></tr></#list></tbody>
  <#if (table.more!0) gt 0><tbody><tr><td class="more" colspan="${columns?size}">… and ${table.more} more rows not printed; totals below count every row</td></tr></tbody></#if>
  <#if totals && table.totals?has_content><tfoot><tr><#list columns as c><td><#if table.totals[c.fieldname]??>${table.totals[c.fieldname]}<#elseif c?index == 0>Total</#if></td></#list></tr></tfoot></#if></table>
  <#else><div class="value empty">None</div></#if>
</#macro>
<#macro value field>
  <#if field.table??><@tableRows field.table/>
  <#elseif field.html??><div class="value rich">${field.html?no_esc}</div>
  <#elseif field.code??><pre>${field.code}</pre>
  <#elseif field.image??><div class="value"><img src="${field.image}" alt="${field.label}"/></div>
  <#elseif field.color??><div class="value"><span class="swatch" style="background:${field.color}"></span>${field.value}</div>
  <#else><div class="value">${field.value!""}</div></#if>
</#macro>
