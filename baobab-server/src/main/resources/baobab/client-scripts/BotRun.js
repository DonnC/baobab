// Ships with Baobab; only contributor mode can change it.
// A run's steps and files, and Pause, Resume, Stop and Try again as the run's state allows. Refresh the page to see new steps.

const escape = text => String(text ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const when = value => value ? new Date(value).toLocaleString() : '';
const STEPS = 200;
const FILES = 20;
const IMAGE = /\.(png|jpe?g|gif|webp)$/i;

// Each control is a server command on the run, not a form save.
function control(frm, label, command, type, question) {
  frm.add_custom_button(label, () => {
    const send = async () => {
      const response = await frm.call({ method: `/api/bots/runs/${encodeURIComponent(frm.metadata.document_name)}/commands`, args: { command } });
      if (response.success) window.baobab?.reload();
    };
    if (question) frm.confirm(question, send); else send();
    return false;
  }, type, false);
}

async function showSteps(frm) {
  const id = frm.metadata.document_id;
  if (!id) return;
  const rows = await window.baobab?.get_list('BotRunStep', STEPS, 0, { filters: [['run', '=', id]], order_by: 'seq', order: 'asc' }) ?? [];
  if (!rows.length) { frm.set_df_property('steps_view', 'options', '<p>No steps yet.</p>'); return; }
  const body = rows.map(row => `<tr><td>${escape(row.seq)}</td><td>${escape(row.step)}${Number(row.occurrence) ? ` (${Number(row.occurrence) + 1})` : ''}</td>`
    + `<td>${escape(row.status)}</td><td>${escape(row.tries)}</td><td>${escape(when(row.started_at))}</td><td>${escape(row.note)}</td></tr>`).join('');
  const more = rows.length === STEPS ? `<p>Showing the first ${STEPS} steps. The Bot Run Step list has them all.</p>` : '';
  frm.set_df_property('steps_view', 'options',
    `<table><thead><tr><th>#</th><th>Step</th><th>Status</th><th>Tries</th><th>Started</th><th>Note</th></tr></thead><tbody>${body}</tbody></table>${more}`);
}

// Files the run kept (run.attach), such as screenshots: images show small and open full size.
const extension = fileName => (String(fileName || '').split('.').pop() || 'file').toUpperCase();
async function showFiles(frm) {
  const id = frm.metadata.document_id;
  if (!id) return;
  const rows = await window.baobab?.get_list('File', FILES, 0, {
    filters: [['attached_to_type', '=', 'BotRun'], ['attached_to_id', '=', id]], order_by: 'created_at', order: 'asc' }) ?? [];
  if (!rows.length) { frm.set_df_property('files_view', 'options', '<p>No files.</p>'); return; }
  // A grid of small cards, each named underneath; a click opens the file in a new tab.
  const card = 'display:flex;flex-direction:column;gap:6px;width:180px;text-decoration:none;color:inherit';
  const frame = 'width:180px;height:112px;border:1px solid #e5e7eb;border-radius:6px;overflow:hidden;display:flex;align-items:center;justify-content:center;background:#f9fafb';
  const items = rows.map(row => {
    const url = `/api/core/files/${encodeURIComponent(row.name)}/content`;
    const name = escape(row.file_name || row.name);
    const preview = IMAGE.test(row.file_name || '')
      ? `<img src="${url}" alt="${name}" loading="lazy" style="width:100%;height:100%;object-fit:cover;object-position:top">`
      : `<span style="font-size:12px;color:#6b7280">${escape(extension(row.file_name))}</span>`;
    return `<a href="${url}" target="_blank" rel="noopener" title="Open ${name}" style="${card}"><span style="${frame}">${preview}</span><span style="font-size:13px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${name}</span></a>`;
  }).join('');
  const more = rows.length === FILES ? `<p>Showing the first ${FILES} files.</p>` : '';
  frm.set_df_property('files_view', 'options', `<div style="display:flex;flex-wrap:wrap;gap:16px">${items}</div>${more}`);
}

frm.on('refresh', async (_value, frm) => {
  if (frm.is_new()) return;
  const state = frm.get_value('state');
  if (['Queued', 'Waiting', 'Running'].includes(state)) control(frm, 'Pause', 'pause', 'secondary');
  if (state === 'Paused') control(frm, 'Resume', 'resume', 'primary');
  if (['Failed', 'Needs checking', 'Not started'].includes(state)) control(frm, 'Try again', 'try-again', 'primary',
    state === 'Needs checking' ? 'Try again? A step that stopped halfway runs again, so check the other system first.' : null);
  if (!['Done', 'Failed', 'Stopped', 'Not started'].includes(state)) control(frm, 'Stop', 'stop', 'danger', 'Stop this run? It can\u2019t be started again.');
  await Promise.all([showSteps(frm), showFiles(frm)]);
});
