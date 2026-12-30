// Ships with Baobab; only contributor mode can change it.
// Send and Withdraw are server commands: a sent announcement is a record of what people were told, so it is not edited.

frm.on('refresh', (_value, frm) => {
  if (frm.is_new()) return;
  const status = frm.get_value('status') || 'Draft';
  // Sent or withdrawn, it is a record of what people were told: the server refuses changes, so the fields say so too.
  for (const field of ['subject', 'level', 'message', 'template', 'recipients', 'show_from', 'show_until'])
    frm.set_df_property(field, 'read_only', status !== 'Draft');
  const method = (name) => `/api/document/Announcement/${encodeURIComponent(frm.metadata.document_name)}/method/${name}`;

  if (status === 'Draft') {
    frm.add_custom_button('Send', () => {
      const from = frm.get_value('show_from');
      const later = from && new Date(from).getTime() > Date.now();
      frm.confirm(later ? 'Send it at Show from? It cannot be changed after that.' : 'Send it now? It cannot be changed after that.', async () => {
        const response = await frm.call({ method: method('send'), args: {} });
        if (response.success) {
          frm.msgprint(`Sent to ${response.message.reached} ${response.message.reached === 1 ? 'person' : 'people'}.`);
          window.baobab?.reload();
        }
      });
      return false; // A server command, not a form save.
    }, 'primary', false);
  }

  if (status === 'Sent') {
    frm.add_custom_button('Withdraw', () => {
      frm.confirm('Stop showing it for everyone now? It stays in their notifications.', async () => {
        const response = await frm.call({ method: method('withdraw'), args: {} });
        if (response.success) window.baobab?.reload();
      });
      return false;
    }, 'danger', false);
  }
});
