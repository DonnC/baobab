// Ships with Baobab; only contributor mode can change it.
// Document Type and Channels list what this server has; Field lists the chosen document's fields, and only its date
// fields for the Days before and Days after triggers; Printout layout lists the document's layouts.

const lines = items => items.map(item => item.value === item.label ? item.value : `${item.value} | ${item.label}`).join('\n');
const DATE_TRIGGERS = ['Days before', 'Days after'];
const DATE_TYPES = ['date', 'datetime'];

async function showFields(frm) {
  const documentType = frm.get_value('document_type');
  if (!documentType) return;
  const dated = DATE_TRIGGERS.includes(frm.get_value('trigger_type'));
  const meta = await baobab.get_meta(documentType).catch(() => null);
  const fields = (meta?.fields ?? []).filter(field => !dated || DATE_TYPES.includes(String(field.fieldtype).toLowerCase()));
  frm.set_df_property('field', 'options', lines(fields.map(field => ({ value: field.fieldname, label: field.label || field.fieldname }))));
  showLayouts(frm, documentType);
}

// Printout layout offers only the chosen document's enabled Print Layouts.
function showLayouts(frm, documentType) {
  frm.set_filter('printout_layout', { document_type: documentType, enabled: 1 });
}

frm.on('refresh', async (_value, frm) => {
  const response = await frm.call({ method: '/api/notifications/options', type: 'GET' });
  if (!response.success) return;
  const options = response.message;
  frm.set_df_property('document_type', 'options', lines((options.document_types ?? []).map(type => ({ value: type.name, label: type.label }))));
  frm.set_df_property('channels', 'options',
    lines((options.channel_types ?? []).map(entry => ({ value: entry.type, label: entry.label }))));
  await showFields(frm);
});

// In the Help tab: what the message can use for this trigger. {{ doc.* }} is always the rule's own record; for Report
// sent that record is the Report Schedule, and the run's values come as {{ data.* }}.
function describeMessage(frm) {
  const code = path => `<code>{{ ${path} }}</code>`;
  const reportSent = frm.get_value('trigger_type') === 'Report sent';
  const text = reportSent
    ? `<p>${['data.report', 'data.schedule', 'data.format', 'data.rows'].map(code).join(', ')} for the run, ${code('doc.title')} for the schedule, `
      + `${code('recipient.full_name')}, and ${code('link')} for the file.</p>`
    : `<p>${code('doc.field')} for the ${frm.get_value('document_type') || 'record'}'s fields, such as ${code('doc.name')}, `
      + `and ${code('recipient.full_name')} and ${code('link')}.</p>`;
  frm.set_df_property('message_values', 'options', `<h4>What the message can use</h4>\n${text}`);
}

frm.on('refresh', (_value, frm) => describeMessage(frm));
frm.on('document_type', (_value, frm) => { describeMessage(frm); return showFields(frm); });
frm.on('trigger_type', (_value, frm) => { describeMessage(frm); return showFields(frm); });
