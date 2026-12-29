// Ships with Baobab; only contributor mode can change it.
// System Managers get Turn off or Turn on: the app stays installed with all its records, and the change takes effect at the next start.

frm.on('refresh', async (_value, frm) => {
  if (frm.is_new() || !frm.get_value('installed')) return;
  const roles = frm.metadata?.currentUser?.roles ?? [];
  if (!roles.includes('System Manager')) return;
  const app = frm.get_value('app_id');
  const label = frm.get_value('app_label') || app;
  const on = !!frm.get_value('enabled');

  frm.add_custom_button(on ? 'Turn off' : 'Turn on', async () => {
    const answer = await frm.prompt([{
      id: 'password', fieldname: 'password', label: 'Your password', fieldtype: 'Password', mandatory: true,
      description: on
        ? `${label} stops at the next start. Its records stay, and turning it on brings it back as it was.`
        : `${label} comes back at the next start, as it was.`
    }], undefined, (on ? 'Turn off ' : 'Turn on ') + label);
    if (!answer) return false;
    const response = await frm.call({ method: `/api/system/apps/${encodeURIComponent(app)}/${on ? 'disable' : 'enable'}`, args: { password: answer.password } });
    if (response.success) {
      frm.msgprint(response.message.message);
      window.baobab?.reload();
    }
    return false; // A server command, not a form save.
  }, on ? 'danger' : 'primary', false);
});
