// Ships with Baobab; only contributor mode can change it.
// Start a run of this bot, and its latest runs.

const escape = text => String(text ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const when = value => value ? new Date(value).toLocaleString() : '';
const RECENT = 10;

async function showRuns(frm) {
  const id = frm.metadata.document_id;
  if (!id) return;
  const rows = await window.baobab?.get_list('BotRun', RECENT, 0, { filters: [['bot', '=', id]], order_by: 'created_at', order: 'desc' }) ?? [];
  if (!rows.length) { frm.set_df_property('runs_view', 'options', '<p>No runs yet.</p>'); return; }
  const body = rows.map(row => `<tr><td><a href="/desk/documents/BotRun/${encodeURIComponent(row.name)}">${escape(row.name)}</a></td>`
    + `<td>${escape(row.state)}</td><td>${escape(row.reference_type ? `${row.reference_type} ${row.reference_name ?? ''}` : '')}</td>`
    + `<td>${escape(when(row.started_at))}</td><td>${escape(row.reason)}</td></tr>`).join('');
  const all = `/desk/documents/BotRun?filters=${encodeURIComponent(JSON.stringify([['bot', '=', id]]))}`;
  frm.set_df_property('runs_view', 'options',
    `<table><thead><tr><th>Run</th><th>State</th><th>About</th><th>Started</th><th>Reason</th></tr></thead><tbody>${body}</tbody></table>`
    + `<p><a href="${all}">See all runs</a></p>`);
}

frm.on('refresh', async (_value, frm) => {
  if (frm.is_new()) return;
  if (!frm.get_value('headless'))
    frm.set_intro('Headless is off: the browser opens in a window on the server. Turn it back on once you have watched the bot.', 'orange');
  frm.add_custom_button('Start', () => {
    frm.prompt([{ fieldname: 'input', label: 'Input (JSON, optional)', fieldtype: 'Code', options: 'JSON' },
                { fieldname: 'key', label: 'Key (optional)', fieldtype: 'Data' }], async values => {
      let input = {};
      try { input = values.input ? JSON.parse(values.input) : {}; } catch { frm.msgprint('Input is not valid JSON.'); return; }
      const response = await frm.call({ method: `/api/bots/${encodeURIComponent(frm.metadata.document_name)}/runs`,
        args: { input, key: values.key || undefined } });
      if (response.success) window.baobab?.go_to(`/desk/documents/BotRun/${encodeURIComponent(response.message.id)}`);
    }, 'Start ' + (frm.get_value('label') || frm.metadata.document_name));
    return false;
  }, 'primary', false);
  await showRuns(frm);
});
