// Ships with Baobab; only contributor mode can change it.
// Preview shows the header and footer as typed (saved or not) on a sample page, in a sandboxed frame.

function framed(html) {
  const source = String(html).replace(/&/g, '&amp;').replace(/"/g, '&quot;');
  return `<iframe sandbox title="Letterhead preview" srcdoc="${source}" style="width:100%;height:680px;border:0;display:block;background:#fff"></iframe>`;
}

frm.on('refresh', (_value, frm) => {
  if (frm.metadata.read_only) return;
  frm.add_custom_button('Preview', async () => {
    const response = await frm.call({
      method: '/api/print/letterhead-preview', freeze: true, freeze_message: 'Printing preview',
      args: { header: frm.get_value('header') ?? '', footer: frm.get_value('footer') ?? '' }
    });
    if (!response.success) return false;
    await frm.prompt([{ id: 'letterhead-preview', fieldname: 'preview', fieldtype: 'Html', label: '', options: framed(response.message.html) }],
      undefined, `Preview: ${frm.get_value('title') || 'Letterhead'}`, true);
    return false; // Only a preview, not a form save.
  }, 'secondary', false);
});
