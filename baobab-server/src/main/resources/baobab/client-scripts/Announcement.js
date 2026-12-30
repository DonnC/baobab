// Ships with Baobab; only contributor mode can change it.
// Send and Withdraw are server commands: a sent announcement is a record of what people were told, so it is not edited.

/** A date and time as the form's picker writes it, in the browser's local time: 2027-01-07T17:42. */
const localDateTime = (date) => {
  const pad = (number) => String(number).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
};

frm.on('refresh', (_value, frm) => {
  if (frm.is_new()) {
    // Most announcements are for everyone, for about a week; both can be changed before saving.
    const recipients = frm.get_value('recipients');
    if (!recipients || (Array.isArray(recipients) && !recipients.length)) frm.set_value('recipients', ['everyone']);
    if (!frm.get_value('show_until')) frm.set_value('show_until', localDateTime(new Date(Date.now() + 7 * 24 * 60 * 60 * 1000)));
    return;
  }
  const status = frm.get_value('status') || 'Draft';
  // Sent or withdrawn, it is a record of what people were told: the server refuses changes, so the fields say so too.
  for (const field of ['subject', 'level', 'shown_as', 'message', 'template', 'needs_acknowledgement', 'action_label',
    'action_link', 'recipients', 'show_from', 'show_until'])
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
