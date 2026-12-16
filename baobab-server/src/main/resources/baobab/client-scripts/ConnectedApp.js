// Ships with Baobab; only contributor mode can change it.
// A saved server app gets New secret; the form says so when signing in to other apps is off.

frm.on('refresh', async (_value, frm) => {
  const server = frm.get_value('app_type') !== 'Browser or mobile';
  if (!frm.is_new() && server && !frm.metadata.read_only) {
    frm.add_custom_button('New secret', async () => {
      const answer = await frm.prompt([], undefined, 'New secret? The old one stops working.');
      if (!answer) return false;
      const response = await frm.call({ method: `/api/connected-apps/${encodeURIComponent(frm.metadata.document_name)}/secret`, args: {} });
      if (response.success) {
        await frm.prompt([
          { id: 'id', fieldname: 'id', label: 'Client ID', fieldtype: 'Data', read_only: true, default: response.message.client_id },
          { id: 'secret', fieldname: 'secret', label: 'Secret', fieldtype: 'Data', read_only: true, default: response.message.client_secret,
            description: 'Copy it now. It is not shown again.' }
        ], undefined, 'New secret');
      }
      return false; // A server command, not a form save.
    }, 'secondary', false);
  }
  const options = await frm.call({ method: '/api/connected-apps/options', type: 'GET' });
  if (options.success && !options.message.enabled) {
    frm.set_intro('Off until the server setting baobab.security.sso.enabled is true.', 'orange');
  }
});
