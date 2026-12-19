// Ships with Baobab; only contributor mode can change it.
// Type and Provider list what this server has installed, Settings shows the chosen provider's example, and a saved
// channel gets Send test.

const lines = items => items.map(item => item.value === item.label ? item.value : `${item.value} | ${item.label}`).join('\n');

let installed = [];

const providersOf = frm => installed.find(entry => entry.type === frm.get_value('channel_type'))?.providers ?? [];

function showExample(frm) {
  const chosen = providersOf(frm).find(entry => entry.provider === frm.get_value('provider'));
  frm.set_df_property('settings', 'placeholder', chosen?.settings_example ?? '');
}

function showProviders(frm) {
  const providers = providersOf(frm);
  frm.set_df_property('provider', 'options', lines(providers.map(entry => ({ value: entry.provider, label: entry.label }))));
  if (providers.length && !providers.some(entry => entry.provider === frm.get_value('provider'))) {
    frm.set_value('provider', providers[0].provider);
  }
  showExample(frm);
}

function addSendTest(frm) {
  if (frm.is_new() || frm.metadata.read_only) return;
  frm.add_custom_button('Send test', async () => {
    const email = frm.get_value('channel_type') === 'email';
    const values = await frm.prompt([{
      id: 'to', fieldname: 'to', label: email ? 'Email' : 'To', fieldtype: 'Data',
      mandatory: email, default: email ? frm.metadata.currentUser?.email ?? '' : ''
    }], undefined, 'Send test');
    if (!values) return false;
    const to = String(values.to ?? '').trim();
    const response = await frm.call({
      method: `/api/notifications/channels/${encodeURIComponent(frm.metadata.document_name)}/test`,
      args: to ? { to } : {}
    });
    if (response.success) frm.msgprint(to ? `Test sent to ${to}.` : 'Test sent.', 'success');
    return false; // A server command, not a form save.
  }, 'secondary', false);
}

frm.on('refresh', async (_value, frm) => {
  const response = await frm.call({ method: '/api/notifications/options', type: 'GET' });
  if (!response.success) return;
  // System is Desk's own inbox; it needs no channel record.
  installed = (response.message.channel_types ?? []).filter(entry => entry.type !== 'system');
  frm.set_df_property('channel_type', 'options', lines(installed.map(entry => ({ value: entry.type, label: entry.label }))));
  if (!frm.get_value('channel_type') && installed.length) frm.set_value('channel_type', installed[0].type);
  showProviders(frm);
  addSendTest(frm);
});

frm.on('channel_type', (_value, frm) => showProviders(frm));
frm.on('provider', (_value, frm) => showExample(frm));
