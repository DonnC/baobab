// Ships with Baobab; only contributor mode can change it.
// Publish, Disable and Enable move a workflow between Draft, Published and Disabled. The server checks the rules:
// the definition in full on publishing, one published workflow per document, and the workflow action on it.

function statusButton(frm, label, to, message, type) {
  frm.add_custom_button(label, () => new Promise(resolve => {
    frm.confirm(message, () => {
      frm.set_value('status', to);
      resolve(); // Saving sends the new status; the server refuses it with the reason when a rule says no.
    }, () => resolve(false));
  }), type, false);
}

frm.on('refresh', (_value, frm) => {
  frm.clear_custom_buttons();
  if (frm.metadata.read_only) return;
  const status = String(frm.get_value('status') ?? 'Draft');
  const shipped = Boolean(frm.get_value('app'));
  // A published version never changes; a shipped one belongs to its app.
  const guided = String(frm.get_value('editor') || 'Guided') !== 'JSON';
  // Guided mode writes the JSON from the tables on save; only drafts change at all.
  frm.set_df_property('definition', 'read_only', status !== 'Draft' || shipped || guided);
  frm.set_df_property('editor', 'read_only', status !== 'Draft' || shipped);
  for (const table of ['steps', 'approvers', 'moves', 'workflow_name', 'document_type'])
    frm.set_df_property(table, 'read_only', status !== 'Draft' || shipped);
  frm.set_df_property('status', 'read_only', true);
  if (frm.is_new()) return;
  if (status === 'Draft') {
    statusButton(frm, 'Publish', 'Published',
      'Publish this workflow? It is checked in full, and new records of its document start it straight away.', 'primary');
  } else if (status === 'Published') {
    statusButton(frm, 'Disable', 'Disabled',
      'Disable this workflow? New records stop starting it; records already in it finish on it. You can enable it again later.', 'secondary');
  } else if (status === 'Disabled') {
    statusButton(frm, 'Enable', 'Published',
      'Enable this workflow again? Another workflow published for the same document must be disabled first.', 'primary');
  }
});

frm.on('editor', (_value, frm) => frm.trigger('refresh'));
