<#-- One zone of a Print Layout's design: rows of blocks side by side, each block printed by its type. -->
<#include "values.ftlh">
<#list rows as row>
<#if row?size == 1 && row[0].type == "page_break"><div class="page-break"></div><#continue></#if>
<table class="design-row"><tr>
<#list row as block>
<td style="width:${block.width}%; text-align:${block.align}">
<#if block.boxed><div class="box"></#if>
<#switch block.type>
  <#case "field"><div class="field"><#if block.label><div class="label">${block.field.label}</div></#if><@value block.field/></div><#break>
  <#case "fields">
    <table class="design-fields"><#list block.lines as line><tr><#list line as field><td style="width:${100 / block.columns}%"><div class="field"><#if block.label><div class="label">${field.label}</div></#if><@value field/></div></td></#list></tr></#list></table><#break>
  <#case "table"><div class="field"><#if block.label><div class="label">${block.field.label}</div></#if><@tableRows block.field.table block.columns block.totals/></div><#break>
  <#case "text"><div class="design-text">${block.html?no_esc}</div><#break>
  <#case "html"><div class="design-html">${block.html?no_esc}</div><#break>
  <#case "heading"><#if block.level == 1><h1 class="step">${block.text}</h1><#elseif block.level == 3><h3>${block.text}</h3><#else><h2>${block.text}</h2></#if><#break>
  <#case "image"><img src="${block.image}" alt="" style="max-height:${block.height}mm; max-width:100%"/><#break>
  <#case "divider"><hr class="design-divider"/><#break>
  <#case "spacer"><div style="height:${block.height}mm"></div><#break>
  <#case "approvals">
    <#if block.label><div class="label">Approvals</div></#if>
    <#if block.decisions?has_content>
    <table class="rows"><thead><tr><th>Step</th><th>By</th><th>Decision</th><#if block.reasons><th>Reason</th></#if><th>When</th></tr></thead>
    <tbody><#list block.decisions as d><tr><td>${d.step}</td><td>${d.by}</td><td>${d.action}</td><#if block.reasons><td>${d.reason}</td></#if><td>${d.at}</td></tr></#list></tbody></table>
    <#else><div class="value empty">No decisions yet</div></#if><#break>
  <#case "barcode"><img data-barcode="${block.format}" data-value="${block.value}" data-size="${block.size}" data-height="${block.height}" data-label="${block.show_value?c}"/><#break>
  <#case "signoff">
    <table class="signoff"><tr><#list block.lines as line><td><div class="sign-line"></div>${line}<#if block.date><div class="sign-date">Date</div></#if></td></#list></tr></table><#break>
</#switch>
<#if block.boxed></div></#if>
</td>
</#list>
</tr></table>
</#list>
