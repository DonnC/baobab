// Ships with Baobab; only contributor mode can change it.
// Workflow Delegation: "Only for" lists the documents that have a workflow, from the short document list.

frm.on('refresh', async (_value, frm) => {
  const response = await frm.call({ method: '/api/core/document', type: 'GET' });
  if (!response.success) return;
  const types = (response.message ?? []).filter(type => type.workflow)
    .map(type => `${type.resource_name} | ${type.resource_label ?? type.resource_name}`);
  frm.set_df_property('document_type', 'options', ['', ...types].join('\n'));
});
