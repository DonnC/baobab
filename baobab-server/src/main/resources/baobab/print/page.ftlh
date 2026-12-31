<#-- The printed page: paper, a header on the first page, the body, and a footer on every page with its page number.
     The layout's own header, body, footer and styles arrive already rendered; empty ones fall back to the form's. -->
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<title>${document.label} ${document.name}</title>
<style>
<#if page.roll!false>
@page { size: ${page.paper}; margin: 3mm; }
#print-footer { font-size: 7pt; color: #374151; margin-top: 8px; text-align: center; }
<#else>
@page {
  size: ${page.paper} ${page.orientation};
  margin: ${page.margin}mm ${page.margin}mm ${page.margin + 8}mm ${page.margin}mm;
  @bottom-left { content: element(footer); }
  @bottom-right { content: "Page " counter(page) " of " counter(pages); font-family: Helvetica, Arial, sans-serif; font-size: 8pt; color: #6b7280; }
}
#print-footer { position: running(footer); font-size: 8pt; color: #6b7280; }
</#if>
#print-footer .letterfoot { margin-bottom: 2px; }
.letterhead { margin-bottom: 12px; }
.print-header.under-letterhead { border-bottom: none; padding-bottom: 0; margin-bottom: 16px; }
body { font-family: Helvetica, Arial, sans-serif; font-size: 10pt; color: #111827; line-height: 1.35; margin: 0; }
.print-header { display: table; width: 100%; border-bottom: 2px solid ${branding.color}; padding-bottom: 8px; margin-bottom: 14px; }
.print-header .brand, .print-header .what { display: table-cell; vertical-align: bottom; }
.print-header .what { text-align: right; }
.print-header img { max-height: 40px; max-width: 160px; }
.print-header .product { font-size: 13pt; font-weight: bold; }
.print-header .kind { font-size: 9pt; color: #6b7280; text-transform: uppercase; letter-spacing: 0.04em; }
.print-header .title { font-size: 14pt; font-weight: bold; }
table.design-row { width: 100%; border-collapse: collapse; table-layout: fixed; margin-bottom: 6px; }
table.design-row > tbody > tr > td, table.design-row > tr > td { vertical-align: top; padding: 0 8px 0 0; }
table.design-fields { width: 100%; border-collapse: collapse; table-layout: fixed; }
table.design-fields td { vertical-align: top; padding: 0 8px 0 0; }
.design-text p { margin: 0 0 6px; }
hr.design-divider { border: none; border-top: 1px solid #d1d5db; margin: 6px 0; }
.page-break { page-break-after: always; }
.box { border: 1px solid #d1d5db; border-radius: 4px; padding: 6px 8px; }
table.signoff { width: 100%; border-collapse: collapse; table-layout: fixed; margin-top: 8px; }
table.signoff td { vertical-align: top; padding: 0 16px 0 0; font-size: 9pt; color: #374151; }
.sign-line { border-bottom: 1px solid #6b7280; height: 28px; margin-bottom: 3px; }
.sign-date { margin-top: 10px; border-top: 1px solid #d1d5db; padding-top: 2px; width: 60%; }
h1.step { font-size: 12.5pt; margin: 18px 0 4px; color: ${branding.color}; page-break-after: avoid; }
h1.step:first-child { margin-top: 0; }
.print-header .lines { font-size: 8pt; color: #6b7280; margin-top: 3px; line-height: 1.3; }
table.rows tfoot td { font-weight: bold; border-top: 1px solid #9ca3af; border-bottom: none; }
table.rows.wide { font-size: 8.5pt; }
table.rows.wide th, table.rows.wide td { padding: 3px 4px; }
h2 { font-size: 11pt; margin: 14px 0 6px; padding-bottom: 3px; border-bottom: 1px solid #e5e7eb; page-break-after: avoid; }
.columns { display: table; width: 100%; table-layout: fixed; }
.column { display: table-cell; vertical-align: top; padding-right: 14px; }
.field { margin: 0 0 7px; page-break-inside: avoid; }
.label { font-size: 8pt; color: #6b7280; text-transform: uppercase; letter-spacing: 0.03em; }
.value { white-space: pre-wrap; word-wrap: break-word; }
.value img { max-width: 100%; max-height: 220px; }
.swatch { display: inline-block; width: 10px; height: 10px; border: 1px solid #d1d5db; margin-right: 4px; }
pre { white-space: pre-wrap; word-wrap: break-word; font-family: Courier, monospace; font-size: 8.5pt; background: #f9fafb; padding: 6px; margin: 0; }
table.rows { width: 100%; border-collapse: collapse; margin: 4px 0 10px; -fs-table-paginate: paginate; }
table.rows th { text-align: left; font-size: 8pt; color: #374151; background: #f3f4f6; border-bottom: 1px solid #d1d5db; padding: 4px 6px; }
table.rows td { border-bottom: 1px solid #e5e7eb; padding: 4px 6px; vertical-align: top; }
table.rows thead { display: table-header-group; }
table.rows tr { page-break-inside: avoid; }
.empty { color: #9ca3af; }
@media screen {
  body { max-width: 820px; margin: 24px auto; padding: 0 24px; display: flex; flex-direction: column; }
  #print-footer { order: 2; margin-top: 24px; border-top: 1px solid #e5e7eb; padding-top: 6px; }
}
<#if page.roll!false>
/* A receipt roll: one narrow column, small type, no page numbers. */
body { font-size: 8pt; line-height: 1.3; }
.columns, .column { display: block; padding-right: 0; }
.print-header { display: block; text-align: center; border-bottom-width: 1px; padding-bottom: 4px; margin-bottom: 6px; }
.print-header .brand, .print-header .what { display: block; text-align: center; }
.print-header img { max-height: 28px; }
.print-header .title { font-size: 10pt; }
.letterhead { margin-bottom: 6px; }
h2 { font-size: 8.5pt; margin: 6px 0 3px; }
table.rows { margin: 2px 0 6px; }
table.rows th, table.rows td { padding: 2px 1px; font-size: 7.5pt; }
@media screen { body { max-width: ${page.width}mm; margin: 16px auto; padding: 3mm; background: #fff; display: block; } #print-footer { border-top: none; } }
</#if>
</style>
<#if page.roll!false><meta name="baobab-roll-width" content="${page.width}"></#if>
<#if styles?has_content><style>${styles?no_esc}</style></#if>
<#if stamp?has_content><style>#print-stamp { position: fixed; top: 40%; left: 0; right: 0; text-align: center; transform: rotate(-30deg); font-size: 72pt; font-weight: bold; letter-spacing: 6pt; color: rgba(200, 30, 30, 0.18); z-index: 1000; }</style></#if>
<#list notes![] as note><meta name="baobab-print-note" content="${note}"></#list>
</head>
<body>
<#if stamp?has_content><div id="print-stamp">${stamp}</div></#if>
<#macro pageFooter><div id="print-footer"><#if footer?has_content>${footer?no_esc}<#else><#if branding.footer_html?has_content><div class="letterfoot">${branding.footer_html?no_esc}</div></#if>${document.label} ${document.name} · Printed ${printed.at} by ${printed.by}</#if></div></#macro>
<#-- On sheets the footer repeats at the bottom of every page; on a receipt roll it ends the receipt. -->
<#if !(page.roll!false)><@pageFooter/></#if>
<#if header?has_content>${header?no_esc}<#else>
<#if branding.letterhead!false><div class="letterhead">${branding.header_html?no_esc}</div></#if>
<div class="print-header<#if branding.letterhead!false> under-letterhead</#if>">
  <#if !(branding.letterhead!false)>
  <div class="brand"><#if branding.logo?has_content><img src="${branding.logo}" alt=""/><#else><span class="product">${branding.name}</span></#if>
    <#if branding.header_html?has_content><div class="lines">${branding.header_html?no_esc}</div></#if></div>
  </#if>
  <div class="what"><div class="kind">${document.label}</div><div class="title">${document.title}</div></div>
</div>
</#if>
<main><#if body?has_content>${body?no_esc}<#else><#include "form.ftlh"></#if></main>
<#if page.roll!false><@pageFooter/></#if>
</body>
</html>
