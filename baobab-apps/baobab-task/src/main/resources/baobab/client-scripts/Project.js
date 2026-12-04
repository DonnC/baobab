// Tasks at a glance: this project's tasks, read live from the Task list API.
// Shows progress, where the work stands and what needs attention. Each count opens the matching tasks.

const STATUSES = [
  { name: 'Open', color: '#2563eb', soft: '#eff6ff' },
  { name: 'In Progress', color: '#d97706', soft: '#fffbeb' },
  { name: 'Blocked', color: '#dc2626', soft: '#fef2f2' },
  { name: 'Done', color: '#16a34a', soft: '#f0fdf4' }
];

const DAY = 24 * 60 * 60 * 1000;

const escape = text => String(text ?? '').replace(/[&<>"']/g, c =>
  ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);

const taskList = filters => '/desk/app/Task?filters=' + encodeURIComponent(JSON.stringify(filters));

const daysBetween = (from, to) => Math.round((new Date(to) - new Date(from)) / DAY);

function timeLeft(endDate, today) {
  if (!endDate) return { text: 'No end date', color: '#64748b' };
  const days = daysBetween(today, endDate);
  if (days > 1) return { text: `${days} days left`, color: days <= 7 ? '#d97706' : '#16a34a' };
  if (days === 1) return { text: 'Ends tomorrow', color: '#d97706' };
  if (days === 0) return { text: 'Ends today', color: '#d97706' };
  return { text: `${-days} day${days === -1 ? '' : 's'} past the end date`, color: '#dc2626' };
}

async function loadPulse(projectId, today) {
  const mine = ['project', '=', projectId];
  const [counts, blocked, overdue] = await Promise.all([
    Promise.all(STATUSES.map(status => baobab.get_count('Task', [mine, ['status', '=', status.name]]))),
    baobab.get_list('Task', 5, 0, { filters: [mine, ['status', '=', 'Blocked']], order_by: 'due_date' }),
    baobab.get_list('Task', 5, 0, {
      filters: [mine, ['status', '!=', 'Done'], ['status', '!=', 'Blocked'], ['due_date', '<', today]],
      order_by: 'due_date'
    })
  ]);
  const attention = [
    ...blocked.map(task => ({ task, reason: 'Blocked', color: '#dc2626' })),
    ...overdue.map(task => ({ task, reason: `${daysBetween(task.due_date, today)}d overdue`, color: '#d97706' }))
  ];
  return { counts, attention };
}

function render(projectId, endDate, today, { counts, attention }) {
  const total = counts.reduce((sum, count) => sum + count, 0);
  const done = counts[STATUSES.findIndex(status => status.name === 'Done')];
  const percent = total ? Math.round((done / total) * 100) : 0;
  const left = timeLeft(endDate, today);
  const mine = ['project', '=', projectId];

  const bar = total
    ? STATUSES.map((status, i) => counts[i]
        ? `<span title="${status.name}: ${counts[i]}" style="width:${(counts[i] / total) * 100}%;background:${status.color}"></span>`
        : '').join('')
    : '<span style="width:100%;background:#e2e8f0"></span>';

  const tiles = STATUSES.map((status, i) => `
    <a href="${taskList([mine, ['status', '=', status.name]])}" style="display:block;padding:10px 12px;border-radius:10px;
       background:${status.soft};text-decoration:none;border:1px solid transparent">
      <div style="font-size:22px;font-weight:700;color:${status.color};line-height:1">${counts[i]}</div>
      <div style="margin-top:4px;font-size:12px;color:#475569">${status.name}</div>
    </a>`).join('');

  const rows = attention.length
    ? attention.map(({ task, reason, color }) => `
      <a href="/desk/app/Task/${encodeURIComponent(task.name)}" style="display:flex;align-items:center;gap:10px;padding:8px 0;
         border-top:1px solid #f1f5f9;text-decoration:none;color:#0f172a">
        <span style="flex:none;font:600 11px ui-monospace,monospace;color:#64748b">${escape(task.name)}</span>
        <span style="flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:13px">${escape(task.subject)}</span>
        <span style="flex:none;padding:2px 8px;border-radius:999px;font-size:11px;font-weight:600;color:${color};background:${color}14">${reason}</span>
      </a>`).join('')
    : '<p style="margin:0;padding:8px 0;font-size:13px;color:#64748b">Nothing blocked or overdue.</p>';

  return `
  <section style="display:grid;gap:16px;padding:16px;font-family:inherit;color:#0f172a">
    <header style="display:flex;align-items:baseline;justify-content:space-between;gap:12px">
      <div>
        <div style="font-size:28px;font-weight:700;line-height:1">${percent}%<span style="margin-left:8px;font-size:13px;font-weight:500;color:#64748b">
          done · ${done} of ${total} task${total === 1 ? '' : 's'}</span></div>
      </div>
      <span style="font-size:12px;font-weight:600;color:${left.color}">${left.text}</span>
    </header>
    <div style="display:flex;height:8px;overflow:hidden;border-radius:999px;gap:2px">${bar}</div>
    <div style="display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:8px">${tiles}</div>
    <div>
      <div style="display:flex;justify-content:space-between;align-items:baseline;margin-bottom:2px">
        <span style="font-size:12px;font-weight:600;text-transform:uppercase;letter-spacing:.06em;color:#64748b">Needs attention</span>
        <a href="${taskList([mine])}" style="font-size:12px;color:#2563eb;text-decoration:none">All tasks →</a>
      </div>
      ${rows}
    </div>
  </section>`;
}

async function showPulse(frm) {
  if (frm.is_new()) {
    frm.set_value('ops_terminal', '<p style="padding:16px;color:#64748b">Save the project to see its tasks here.</p>');
    return;
  }
  const projectId = frm.metadata.document_id;
  const today = baobab.today();
  try {
    const pulse = await loadPulse(projectId, today);
    frm.set_value('ops_terminal', render(projectId, frm.get_value('end_date'), today, pulse));
  } catch (error) {
    frm.set_value('ops_terminal', '<p style="padding:16px;color:#64748b">Tasks could not be loaded.</p>');
  }
}

frm.on('refresh', (_value, frm) => showPulse(frm));
frm.on('end_date', (_value, frm) => showPulse(frm));

frm.on('status', (value, frm) => {
  frm.set_df_property('project_name', 'read_only', value === 'Done' ? 1 : 0);
});
