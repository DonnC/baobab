// Ships with Baobab; only contributor mode can change it.
// Housekeeping and Backups apply to the whole site, so only the main workspace's values count: other workspaces don't see them.
// Backups kept lists what GET /api/system/backups returns; Back up now asks the server for one (it asks the person to confirm it is them).

const escape = (value) => String(value ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const size = (bytes) => bytes >= 1073741824 ? `${(bytes / 1073741824).toFixed(1)} GB` : bytes >= 1048576 ? `${(bytes / 1048576).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`;
const when = (value) => value ? new Date(value).toLocaleString() : '';

async function showBackups(frm) {
  const response = await frm.call({ method: '/api/system/backups', type: 'GET' });
  if (!response.success) return;
  const status = response.message;
  const failed = (status.runs ?? []).find((run) => run.status === 'Failed');
  const lines = [];
  if (!status.serverAllows) lines.push('<p><b>Automatic backups are turned off on the server</b> (<code>baobab.backup.enabled</code>).</p>');
  else if (status.nextRun) lines.push(`<p>Next backup: ${escape(when(status.nextRun))}, to ${escape(status.destination)}${status.encrypted ? ', encrypted' : ''}.</p>`);
  else lines.push(`<p>Automatic backups are off. Backups go to ${escape(status.destination)}.</p>`);
  if (failed && (!status.backups?.length || new Date(failed.startedAt) > new Date(status.backups[0].createdAt))) {
    lines.push(`<p><b>The last backup failed</b> (${escape(when(failed.startedAt))}): ${escape(failed.message)}</p>`);
  }
  lines.push(status.backups?.length
    ? '<table><tr><th>Made</th><th>Size</th><th>Uploaded files</th><th>By</th></tr>'
      + status.backups.map((backup) => `<tr><td>${escape(when(backup.createdAt))}</td><td>${escape(size(backup.bytes))}</td>`
        + `<td>${!backup.files ? 'Not included' : backup.filesFull ? 'All' : `${escape(backup.filesInArchive)} changed`}</td>`
        + `<td>${escape(backup.trigger === 'schedule' ? 'Schedule' : backup.trigger ?? '')}</td></tr>`).join('') + '</table>'
    : '<p>No backups yet.</p>');
  frm.set_df_property('backup_status', 'options', lines.join(''));
}

frm.on('refresh', (_value, frm) => {
  const workspace = frm.metadata?.tenant?.id;
  const main = !workspace || workspace === 'default';
  frm.set_step_hidden('system-settings-tab-housekeeping', !main);
  frm.set_step_hidden('system-settings-tab-backups', !main);
  const roles = frm.metadata?.currentUser?.roles ?? [];
  if (!main || !roles.includes('System Manager')) return;
  showBackups(frm);
  frm.add_custom_button('Back up now', () => {
    frm.confirm('Back up the whole site now? It runs in the background; Background Jobs shows it.', async () => {
      const response = await frm.call({ method: '/api/system/backups/run', type: 'POST' });
      if (response.success) {
        frm.msgprint('The backup is running in the background.');
        showBackups(frm);
      }
    });
    return false; // A server command, not a form save.
  }, 'primary', false);
});
