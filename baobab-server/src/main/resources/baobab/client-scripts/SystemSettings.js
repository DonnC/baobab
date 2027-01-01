// Ships with Baobab; only contributor mode can change it.
// Housekeeping and Backups apply to the whole site, so only the main workspace's values count: other workspaces don't see them.
// Servers lists what GET /api/system/servers returns: every running server and what is wrong between them.
// Shared caches lists GET /api/system/caches (reads counted since each server started); Clear a cache empties one everywhere.
// Usage shows GET /api/usage: people who signed in, and the document types opened most in this workspace.
// App keys in Redis lists GET /api/system/redis/{app}/keys: one app's own keys in the main workspace, names only, no values.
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

async function showServers(frm) {
  const response = await frm.call({ method: '/api/system/servers', type: 'GET' });
  if (!response.success) return;
  const { servers = [], problems = [], sharedStore } = response.message;
  const lines = [];
  lines.push(problems.length
    ? problems.map((problem) => `<p><b>${escape(problem)}</b></p>`).join('')
    : '<p>No problems between the servers.</p>');
  if (!sharedStore) lines.push('<p>This server runs without Redis, so it sees only itself.</p>');
  lines.push('<table><tr><th>Server</th><th>Version</th><th>Started</th><th>Runs jobs</th><th>Site key</th></tr>'
    + servers.map((server, index) => `<tr><td>${escape(server.host)}:${escape(server.port)}${index === 0 ? ' (this one)' : ''}</td>`
      + `<td>${escape(server.version)}</td><td>${escape(when(server.startedAt))}</td><td>${server.runsJobs ? 'Yes' : 'No'}</td>`
      + `<td><code>${escape(server.siteKey ?? '')}</code></td></tr>`).join('') + '</table>');
  frm.set_df_property('server_status', 'options', lines.join(''));
}

async function showCaches(frm) {
  const response = await frm.call({ method: '/api/system/caches', type: 'GET' });
  if (!response.success) return [];
  const caches = response.message ?? [];
  frm.set_df_property('cache_status', 'options', caches.length
    ? '<table><tr><th>Cache</th><th>Found</th><th>Not found</th><th>Found %</th></tr>'
      + caches.map((cache) => `<tr><td><code>${escape(cache.name)}</code></td><td>${escape(cache.hits)}</td><td>${escape(cache.misses)}</td>`
        + `<td>${cache.hits + cache.misses ? Math.round((cache.hits * 100) / (cache.hits + cache.misses)) : ''}</td></tr>`).join('') + '</table>'
    : '<p>No cache has been read since the servers started.</p>');
  return caches.map((cache) => cache.name);
}

async function showUsage(frm) {
  const response = await frm.call({ method: '/api/usage', type: 'GET' });
  if (!response.success) return;
  const { signIns, mostOpened = [] } = response.message;
  const lines = [`<p>People who signed in: <b>${escape(signIns.today)}</b> today, <b>${escape(signIns.lastWeek)}</b> in the last 7 days, `
    + `<b>${escape(signIns.lastMonth)}</b> in the last 30 days.</p>`];
  lines.push(mostOpened.length
    ? '<table><tr><th>Opened most</th><th>Times</th></tr>'
      + mostOpened.map((type) => `<tr><td>${escape(type.label)}</td><td>${escape(type.count)}</td></tr>`).join('') + '</table>'
    : '<p>Nothing opened yet.</p>');
  frm.set_df_property('usage_status', 'options', lines.join(''));
}

frm.on('refresh', (_value, frm) => {
  const workspace = frm.metadata?.tenant?.id;
  const main = !workspace || workspace === 'default';
  frm.set_step_hidden('system-settings-tab-housekeeping', !main);
  frm.set_step_hidden('system-settings-tab-backups', !main);
  frm.set_step_hidden('system-settings-tab-servers', !main);
  const roles = frm.metadata?.currentUser?.roles ?? [];
  const manager = roles.includes('System Manager');
  frm.set_step_hidden('system-settings-tab-usage', !manager);
  if (manager) showUsage(frm);
  if (!main || !manager) return;
  showBackups(frm);
  showServers(frm);
  const cacheNames = showCaches(frm);
  frm.add_custom_button('Clear a cache', async () => {
    const names = await cacheNames;
    if (!names.length) { frm.msgprint('No cache has been read since the servers started.'); return false; }
    const values = await frm.prompt([
      { label: 'Cache', fieldname: 'cache', fieldtype: 'Select', options: names.join('\n'), mandatory: 1 }
    ], undefined, 'Clear a cache');
    if (!values?.cache) return false;
    const response = await frm.call({ method: `/api/system/caches/${encodeURIComponent(values.cache)}/clear`, type: 'POST' });
    if (response.success) {
      frm.msgprint(`Cleared ${response.message.dropped} entries. They are filled again as they are read.`);
      showCaches(frm);
    }
    return false; // A server command, not a form save.
  }, 'secondary', false);
  frm.add_custom_button('App keys in Redis', async () => {
    const apps = await frm.call({ method: '/api/system/apps?limit=200', type: 'GET' });
    if (!apps.success) return false;
    const names = (apps.message ?? []).map((app) => app.appId);
    const values = await frm.prompt([
      { label: 'App', fieldname: 'app', fieldtype: 'Select', options: names.join('\n'), mandatory: 1 }
    ], undefined, 'App keys in Redis');
    if (!values?.app) return false;
    const keys = await frm.call({ method: `/api/system/redis/${encodeURIComponent(values.app)}/keys`, type: 'GET' });
    if (!keys.success) return false;
    const left = (millis) => millis < 0 ? 'Kept' : millis >= 86400000 ? `${Math.round(millis / 86400000)} d`
      : millis >= 3600000 ? `${Math.round(millis / 3600000)} h` : `${Math.max(1, Math.round(millis / 60000))} min`;
    frm.set_df_property('redis_keys', 'options', `<p><b>${escape(values.app)}: keys in Redis</b></p>` + (keys.message.length
      ? '<table><tr><th>Key</th><th>Type</th><th>Expires in</th></tr>'
        + keys.message.map((key) => `<tr><td><code>${escape(key.name)}</code></td><td>${escape(key.type)}</td><td>${escape(left(key.millisLeft))}</td></tr>`).join('')
        + `</table>${keys.message.length >= 200 ? '<p>The first 200 keys.</p>' : ''}`
      : '<p>This app keeps no keys of its own in Redis.</p>'));
    return false; // A server command, not a form save.
  }, 'secondary', false);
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
