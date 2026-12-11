// Ships with Baobab; only contributor mode can change it.
// Preview shows a sample email in the layout as typed (saved or not); "Edit built-in layout" copies Baobab's
// layout into the Layout field as a starting point.

// The email in its own sandboxed frame, so Desk's styles do not change how it looks and its markup cannot run.
function framed(html) {
  const source = String(html).replace(/&/g, '&amp;').replace(/"/g, '&quot;');
  return `<iframe sandbox title="Email preview" srcdoc="${source}" style="width:100%;height:620px;border:0;display:block"></iframe>`;
}

function addEmailLayoutButtons(frm) {
  if (frm.metadata.read_only) return;
  frm.add_custom_button('Preview', async () => {
    const response = await frm.call({
      method: '/api/notifications/email-layout/preview', freeze: true, freeze_message: 'Rendering preview',
      args: { html: frm.get_value('html') ?? '', footer: frm.get_value('footer') ?? '' }
    });
    if (!response.success) return false; // frm.call has shown the template error.
    await frm.prompt([{
      id: 'email-layout-preview', fieldname: 'preview', fieldtype: 'Html', label: '', options: framed(response.message.html)
    }], undefined, 'Email preview', true);
    return false; // Only a preview, not a form save.
  }, 'secondary', false);

  const canEdit = frm.metadata.permissions?.documents?.EmailLayout?.write ?? false;
  if (!canEdit) return;
  frm.add_custom_button('Edit built-in layout', async () => {
    const copy = async () => {
      const response = await frm.call({ method: '/api/notifications/email-layout/default', type: 'GET' });
      if (response.success) frm.set_value('html', response.message.html);
    };
    if (String(frm.get_value('html') ?? '').trim()) {
      frm.confirm('Replace the Layout field with the built-in layout?', copy);
    } else {
      await copy();
    }
    return false;
  }, 'secondary', false);
}

frm.on('refresh', (_value, frm) => addEmailLayoutButtons(frm));
