// Ships with Baobab; only contributor mode can change it.
// Run now sends the report at once, as at a scheduled time; Open report shows it. Choose filter values asks for the
// report's own filters. The Delivery tab lists the Notification Rules that send the file and the last runs, from one
// read (GET /api/reports/schedules/<name>/delivery); Send to... adds a rule for this schedule.

const escape = (value) => String(value ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const when = (value) => value ? new Date(value).toLocaleString() : '';

async function showDelivery(frm) {
  const name = frm.metadata.document_name;
  if (!name || frm.is_new()) return;
  const response = await frm.call({ method: `/api/reports/schedules/${encodeURIComponent(name)}/delivery`, type: 'GET' });
  if (!response.success) return;
  const delivery = response.message ?? {};
  const rules = delivery.rules ?? [];
  let who = rules.length
    ? '<ul>' + rules.map((rule) => `<li><a href="/desk/app/NotificationRule/${encodeURIComponent(rule.name)}">${escape(rule.rule_name)}</a>: `
        + `${escape((rule.recipients ?? []).join(', '))}${(rule.channels ?? []).length ? ' · ' + escape(rule.channels.join(', ')) : ''}</li>`).join('') + '</ul>'
    : '<p>No Notification Rule sends this schedule yet, so the file goes only to the person it runs as. Use <b>Send to...</b> to add one.</p>';
  const hidden = delivery.hidden_rules ?? 0;
  if (hidden) who += `<p>${hidden} more ${hidden === 1 ? 'rule sends' : 'rules send'} it, which you can't see.</p>`;
  frm.set_df_property('recipients_list', 'options', who);
  const runs = delivery.runs ?? [];
  frm.set_df_property('past_runs', 'options', runs.length
    ? '<table><thead><tr><th>When</th><th>Result</th><th>Rows</th><th>Ran as</th><th>File</th></tr></thead><tbody>'
      + runs.map((run) => `<tr><td>${escape(when(run.at))}</td><td>${escape(run.result)}</td><td>${escape(run.rows ?? '')}</td>`
        + `<td>${escape(run.scope === 'workspace' ? 'The workspace' : run.run_as ?? '')}</td>`
        + `<td>${run.file ? `<a href="/api/core/files/${encodeURIComponent(run.file)}/download">Download</a>` : ''}</td></tr>`).join('')
      + '</tbody></table>'
    : '<p>No runs yet. <b>Run now</b> makes one.</p>');
}

frm.on('refresh', async (_value, frm) => {
  frm.add_custom_button('Run now', async () => {
    const name = frm.metadata.document_name;
    if (!name || frm.is_new()) { frm.msgprint('Save the schedule first, then run it.'); return false; }
    const response = await frm.call({ method: `/api/reports/schedules/${encodeURIComponent(name)}/run`, type: 'POST' });
    if (response.success) frm.msgprint('Started. Each person and role gets the file in a notification when it is ready.');
    return false;
  }, 'secondary', false);

  // The report's own filters, typed as the report defines them; the answers go into Filter values as JSON.
  frm.add_custom_button('Choose filter values', async () => {
    const report = frm.get_value('report');
    if (!report) { frm.msgprint('Choose the report first.'); return false; }
    const response = await frm.call({ method: `/api/reports/${encodeURIComponent(report)}/filters`, type: 'GET' });
    if (!response.success) return false;
    const filters = response.message ?? [];
    if (!filters.length) { frm.msgprint('This report has no filters to fill in.'); return false; }
    let current = {};
    try { current = JSON.parse(frm.get_value('filter_values') || '{}') ?? {}; } catch { current = {}; }
    // Only values chosen for this schedule are kept: a filter left empty takes the report's default at each run, so
    // a default such as @today-30 keeps moving instead of freezing on today's date.
    const values = await frm.prompt(filters.map((filter) => ({
      label: filter.label, fieldname: filter.fieldname, fieldtype: filter.fieldtype || 'Data', options: filter.options ?? '',
      default: current[filter.fieldname] ?? ''
    })), undefined, 'Filter values (empty: the report\'s default at each run)');
    if (values) {
      const kept = Object.fromEntries(Object.entries(values).filter(([, value]) => value !== '' && value !== null && value !== undefined));
      frm.set_value('filter_values', JSON.stringify(kept, null, 2));
    }
    return false;
  }, 'secondary');

  // A Report sent rule for this schedule, to a role or a person; its form has channels, template and conditions.
  frm.add_custom_button('Send to...', async () => {
    const name = frm.metadata.document_name;
    if (!name || frm.is_new()) { frm.msgprint('Save the schedule first.'); return false; }
    // The same people-and-roles search as the Notify dialog: roles come back as role:<name>, people as their email.
    const chosen = await frm.prompt([
      { label: 'To', fieldname: 'to', fieldtype: 'MultiSelect', mandatory: 1,
        link_config: { data_source: '/api/notifications/recipients', mapping: { id: 'id', title: 'title', description: 'description' } } }
    ], undefined, 'Send each run to');
    const picked = Array.isArray(chosen?.to) ? chosen.to : String(chosen?.to ?? '').split(/[\n,]/);
    const lines = picked.map((value) => String(value).trim()).filter(Boolean)
      .map((value) => (value.startsWith('role:') ? value : `user:${value}`));
    if (!lines.length) return false;
    const title = frm.get_value('title') || 'Report schedule';
    const ruleName = `${title}: send`;
    // Add to the rule Send to... made before, so one schedule keeps one such rule.
    const delivery = await frm.call({ method: `/api/reports/schedules/${encodeURIComponent(name)}/delivery`, type: 'GET', args: { runs: 0 } });
    const existing = (delivery.success ? delivery.message?.rules ?? [] : []).find((rule) => rule.rule_name === ruleName);
    let saved;
    if (existing) {
      const current = await frm.call({ method: `/api/document/NotificationRule/${encodeURIComponent(existing.name)}`, type: 'GET' });
      if (!current.success) { frm.msgprint('The schedule\'s rule could not be read.'); return false; }
      const rule = current.message;
      const have = String(rule.recipients ?? '').split('\n').map((line) => line.trim()).filter(Boolean);
      const added = lines.filter((line) => !have.includes(line));
      if (!added.length) { frm.msgprint('They already get each run.'); return false; }
      saved = await frm.call({ method: `/api/document/NotificationRule/${encodeURIComponent(existing.name)}`, type: 'PUT',
        args: { ...rule, recipients: [...have, ...added].join('\n') } });
    } else {
      saved = await frm.call({ method: '/api/document/NotificationRule', type: 'POST', args: {
        rule_name: ruleName, document_type: 'ReportSchedule', trigger_type: 'Report sent', enabled: 1,
        conditions: JSON.stringify([['name', '=', name]]), recipients: lines.join('\n'),
        subject: '{{ data.report }} is ready', body: '{{ data.rows }} rows, as {{ data.format }}: {{ link }}'
      } });
    }
    if (saved.success) { frm.msgprint('Added. Each run now goes to them too.'); await showDelivery(frm); }
    else frm.msgprint('They could not be added. You may not be allowed to change Notification Rules.');
    return false;
  }, 'secondary');

  frm.add_custom_button('Open report', () => {
    const report = frm.get_value('report');
    if (!report) { frm.msgprint('Choose the report first.'); return false; }
    window.baobab?.go_to(`/desk/reports/${encodeURIComponent(report)}`);
    return false;
  }, 'secondary', false);

  await showDelivery(frm);
});
