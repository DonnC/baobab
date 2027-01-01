// Ships with Baobab; only contributor mode can change it.
// Document lists the documents you may read. Preview prints the newest record of that document with the layout as
// typed (saved or not), in a sandboxed frame.

function framed(html) {
  const source = String(html).replace(/&/g, '&amp;').replace(/"/g, '&quot;');
  return `<iframe sandbox title="Print preview" srcdoc="${source}" style="width:100%;height:680px;border:0;display:block;background:#fff"></iframe>`;
}

async function loadDocuments(frm) {
  const response = await frm.call({ method: '/api/core/document', type: 'GET' });
  if (!response.success) return;
  const current = frm.get_value('document_type');
  const types = (response.message ?? []).filter(type => !type.child)
    .map(type => type.resource_label && type.resource_label !== type.resource_name ? `${type.resource_name} | ${type.resource_label}` : type.resource_name);
  if (current && !types.some(line => line.split(' | ')[0] === current)) types.unshift(current);
  frm.set_df_property('document_type', 'options', types.join('\n'));
}

function addPreview(frm) {
  frm.add_custom_button('Preview', async () => {
    const documentType = frm.get_value('document_type');
    if (!documentType) { frm.msgprint('Choose the Document first.'); return false; }
    const newest = await frm.call({ method: `/api/document/${encodeURIComponent(documentType)}`, type: 'GET', args: { limit: 1, fields: 'name' } });
    const rows = newest.success ? (Array.isArray(newest.message) ? newest.message : newest.message?.data ?? newest.message?.items ?? []) : [];
    if (!rows.length) { frm.msgprint(`Save a ${documentType} record first; Preview prints the newest one.`); return false; }
    const response = await frm.call({
      method: '/api/print/preview', freeze: true, freeze_message: 'Printing preview',
      args: {
        document_type: documentType, record: rows[0].name, title: frm.get_value('title') ?? '',
        paper: frm.get_value('paper') ?? 'A4', orientation: frm.get_value('orientation') ?? 'Portrait',
        margin_mm: frm.get_value('margin_mm') ?? 15, header: frm.get_value('header') ?? '', body: frm.get_value('body') ?? '',
        footer: frm.get_value('footer') ?? '', styles: frm.get_value('styles') ?? '', design: frm.get_value('design') ?? '',
        letterhead: frm.get_value('letterhead') ?? ''
      }
    });
    if (!response.success) return false; // frm.call has shown the template error.
    await frm.prompt([{ id: 'print-layout-preview', fieldname: 'preview', fieldtype: 'Html', label: '', options: framed(response.message.html) }],
      undefined, `Preview: ${documentType} ${rows[0].name}`, true);
    return false; // Only a preview, not a form save.
  }, 'secondary', false);
}

// Open builder edits the Design with blocks, beside a live preview. It needs the layout saved first.
function addBuilder(frm) {
  frm.add_custom_button('Open builder', () => {
    const name = frm.metadata.document_name;
    if (!name || frm.is_new()) { frm.msgprint('Save the layout first, then open the builder.'); return false; }
    window.baobab?.go_to(`/desk/build/print-builder/${encodeURIComponent(name)}`);
    return false;
  }, 'primary', false);
}

frm.on('refresh', async (_value, frm) => {
  await loadDocuments(frm);
  if (!frm.metadata.read_only) { addBuilder(frm); addPreview(frm); }
});
