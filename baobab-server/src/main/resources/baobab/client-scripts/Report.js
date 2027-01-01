// Ships with Baobab; only contributor mode can change it.
// Document lists the documents you may read; App report lists the app reports on this server. Open report shows its rows;
// Open builder edits a Query report by choosing fields instead of writing JSON.

async function loadDocuments(frm) {
  const response = await frm.call({ method: '/api/core/document', type: 'GET' });
  if (!response.success) return;
  const current = frm.get_value('document_type');
  const types = (response.message ?? []).filter(type => !type.child)
    .map(type => type.resource_label && type.resource_label !== type.resource_name ? `${type.resource_name} | ${type.resource_label}` : type.resource_name);
  if (current && !types.some(line => line.split(' | ')[0] === current)) types.unshift(current);
  frm.set_df_property('document_type', 'options', types.join('\n'));
}

async function loadAppReports(frm) {
  const response = await frm.call({ method: '/api/reports/sources', type: 'GET' });
  if (!response.success) return;
  const current = frm.get_value('app_report');
  const lines = Object.entries(response.message ?? {}).map(([key, title]) => `${key} | ${title}`);
  if (current && !lines.some(line => line.split(' | ')[0] === current)) lines.unshift(current);
  frm.set_df_property('app_report', 'options', lines.join('\n'));
}

frm.on('refresh', async (_value, frm) => {
  await Promise.all([loadDocuments(frm), loadAppReports(frm)]);
  if ((frm.get_value('source') || 'Query') === 'Query') {
    frm.add_custom_button('Open builder', () => {
      const name = frm.is_new() ? 'new' : frm.metadata.document_name;
      window.baobab?.go_to(`/desk/reports/${encodeURIComponent(name || 'new')}/builder`);
      return false;
    }, 'secondary', false);
  }
  frm.add_custom_button('Open report', () => {
    const name = frm.metadata.document_name;
    if (!name || frm.is_new()) { frm.msgprint('Save the report first, then open it.'); return false; }
    window.baobab?.go_to(`/desk/reports/${encodeURIComponent(name)}`);
    return false;
  }, 'primary', false);
});
