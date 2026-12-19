// Ships with Baobab; only contributor mode can change it.
// Event lists the events this server declares, by name; Channel lists the installed channel types.

const lines = items => items.map(item => item.value === item.label ? item.value : `${item.value} | ${item.label}`).join('\n');

frm.on('refresh', async (_value, frm) => {
  const response = await frm.call({ method: '/api/notifications/options', type: 'GET' });
  if (!response.success) return;
  const options = response.message;
  frm.set_df_property('event', 'options',
    lines((options.events ?? []).map(event => ({ value: event.name, label: event.label || event.name }))));
  frm.set_df_property('channel_type', 'options',
    lines((options.channel_types ?? []).map(entry => ({ value: entry.type, label: entry.label }))));
});
