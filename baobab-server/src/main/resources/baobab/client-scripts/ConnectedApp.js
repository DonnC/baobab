// Ships with Baobab; only contributor mode can change it.
// A saved app gets Connect, which shows what to enter in the application; a server app gets New secret too.

frm.on('refresh', async (_value, frm) => {
  if (frm.is_new()) return;
  const path = `/api/connected-apps/${encodeURIComponent(frm.metadata.document_name)}`;
  const server = frm.get_value('app_type') !== 'Browser or mobile';
  const load = () => frm.call({ method: `${path}/setup`, type: 'GET' });
  const value = (fieldname, label, text) => ({ id: fieldname, fieldname, label, fieldtype: 'Data', read_only: true, default: text });

  frm.add_custom_button('Connect', async () => {
    const response = await load();
    if (!response.success) return false;
    const setup = response.message;
    await frm.prompt([
      value('discovery', 'Address', setup.discovery),
      value('client_id', 'Client ID', setup.client_id),
      ...setup.examples.map((example, index) => ({
        id: `example_${index}`, fieldname: `example_${index}`, label: example.label,
        fieldtype: 'Code', options: example.language, read_only: true, default: example.code
      }))
    ], undefined, 'Connect ' + frm.get_value('app_name'), true);
    return false; // Nothing to save.
  }, 'secondary', false);

  if (server && !frm.metadata.read_only) {
    frm.add_custom_button('New secret', async () => {
      const answer = await frm.prompt([], undefined, 'New secret? The old one stops working.');
      if (!answer) return false;
      const response = await frm.call({ method: `${path}/secret`, args: {} });
      if (response.success) {
        await frm.prompt([
          value('id', 'Client ID', response.message.client_id),
          { ...value('secret', 'Secret', response.message.client_secret), description: 'Copy it now. It is not shown again.' }
        ], undefined, 'New secret', true);
        await missing();
      }
      return false; // A server command, not a form save.
    }, 'secondary', false);
  }

  let warned = false;
  const missing = async () => {
    const response = await load();
    if (!response.success) return;
    const problems = response.message.problems;
    if (problems.length) frm.set_intro(problems.join('<br>'), 'orange');
    else if (warned) frm.set_intro('Ready to connect.', 'green');
    warned = warned || problems.length > 0;
  };
  await missing();
});
