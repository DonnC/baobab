// Ships with Baobab; only contributor mode can change it.
// Event lists the events this server declares, by name; Channel lists the installed channel types.

const lines = items => items.map(item => item.value === item.label ? item.value : `${item.value} | ${item.label}`).join('\n');

// Under Send for: what the chosen event fills in, so nobody has to guess what {{ data.* }} holds.
let events = [];
const placeholder = path => `{{ ${path} }}`;
function describeEvent(frm) {
  const event = events.find(entry => entry.name === frm.get_value('event'));
  if (!event) {
    frm.set_df_property('event', 'description', 'Placeholders: {{ doc.field }}, {{ data.key }}, {{ recipient.full_name }}, {{ event }}, {{ link }}.');
    return;
  }
  const values = (event.values ?? []).filter(path => path.startsWith('data.'));
  const parts = [];
  if (values.length) parts.push(`This event fills ${values.map(placeholder).join(', ')}`);
  if (event.document_type) parts.push(`{{ doc.field }} reads the ${event.document_type} it is about`);
  parts.push('every message also has {{ recipient.full_name }} and {{ link }}');
  frm.set_df_property('event', 'description', `${parts.join('; ')}.`);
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
  describeEvent(frm);
});

frm.on('event', (_value, frm) => describeEvent(frm));
