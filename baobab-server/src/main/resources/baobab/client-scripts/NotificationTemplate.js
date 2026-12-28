// Ships with Baobab; only contributor mode can change it.
// Event lists the events this server declares, by name; Channel lists the installed channel types.

const lines = items => items.map(item => item.value === item.label ? item.value : `${item.value} | ${item.label}`).join('\n');

// In the Help tab: what the chosen event fills in, so nobody has to guess what {{ data.* }} holds.
let events = [];
const code = path => `<code>{{ ${path} }}</code>`;
function showEventValues(frm) {
  const event = events.find(entry => entry.name === frm.get_value('event'));
  if (!event) {
    frm.set_df_property('event_values', 'options', '');
    return;
  }
  const values = (event.values ?? []).filter(path => path.startsWith('data.'));
  const lines = [];
  lines.push(`<h4>What ${event.label || event.name} fills in</h4>`);
  if (values.length) lines.push(`<p>${values.map(code).join(', ')}</p>`);
  if (event.document_type) lines.push(`<p>${code('doc.field')} reads the ${event.document_type} it is about.</p>`);
  lines.push(`<p>Every message also has ${code('recipient.full_name')} and ${code('link')}.</p>`);
  frm.set_df_property('event_values', 'options', lines.join('\n'));
}

frm.on('refresh', async (_value, frm) => {
  const response = await frm.call({ method: '/api/notifications/options', type: 'GET' });
  if (!response.success) return;
  const options = response.message;
  events = options.events ?? [];
  frm.set_df_property('event', 'options',
    lines(events.map(event => ({ value: event.name, label: event.label || event.name }))));
  frm.set_df_property('channel_type', 'options',
    lines((options.channel_types ?? []).map(entry => ({ value: entry.type, label: entry.label }))));
  showEventValues(frm);
});

frm.on('event', (_value, frm) => showEventValues(frm));
