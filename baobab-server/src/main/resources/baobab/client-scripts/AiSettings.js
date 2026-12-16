// Ships with Baobab; only contributor mode can change it.
// Provider lists what this server has installed, including providers of apps.
// Check connection tests the saved settings and offers the models the provider lists.

function addCheckConnection(frm) {
  const canConfigure = frm.metadata.permissions?.documents?.AiSettings?.write ?? false;
  if (frm.is_new() || frm.metadata.read_only || !canConfigure) return;
  frm.add_custom_button('Check connection', async () => {
    const response = await frm.call({ method: '/api/ai/check', freeze: true, freeze_message: 'Checking connection' });
    if (!response.success) return false; // frm.call has shown what the provider said.
    const ids = (response.message.models ?? []).map(model => model.id).sort();
    if (!ids.length) {
      frm.msgprint('Connected, but the provider listed no models.', 'warning');
      return false;
    }
    const current = String(frm.get_value('model') ?? '');
    const values = await frm.prompt([{
      id: 'ai-check-model', fieldname: 'model', fieldtype: 'Select', label: `Model (${ids.length} available)`,
      options: ids.join('\n'), default: ids.includes(current) ? current : ids[0], mandatory: true,
      description: 'Connected. Choose the model, then save. Cancel keeps the current one.'
    }], undefined, 'Connected');
    if (values?.model && values.model !== current) frm.set_value('model', values.model);
    return false; // A server check, not a form save.
  }, 'secondary', false);
}

async function showProviders(frm) {
  const response = await frm.call({ method: '/api/ai/status', type: 'GET' });
  if (!response.success) return;
  frm.set_df_property('provider', 'options', (response.message.providers ?? []).map(entry => `${entry.id} | ${entry.label}`).join('\n'));
}

frm.on('refresh', (_value, frm) => {
  addCheckConnection(frm);
  return showProviders(frm);
});
