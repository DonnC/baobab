// Ships with Baobab; only contributor mode can change it.
// System Managers get Turn off or Turn on: the app stays installed with all its records, and the change applies at once.

frm.on('refresh', async (_value, frm) => {
  if (frm.is_new() || !frm.get_value('installed')) return;
  const roles = frm.metadata?.currentUser?.roles ?? [];
  if (!roles.includes('System Manager')) return;
  const app = frm.get_value('app_id');
  const label = frm.get_value('app_label') || app;
  const on = !!frm.get_value('enabled');

  frm.add_custom_button(on ? 'Turn off' : 'Turn on', () => {
    const question = on
      ? `Turn off ${label}? It stops at once for everyone. Its records stay, and turning it on brings it back as it was.`
      : `Turn on ${label}? It comes back at once, as it was.`;
    // The server asks the person to confirm it is them first; Desk opens its own confirmation page for that.
    frm.confirm(question, async () => {
      const response = await frm.call({ method: `/api/system/apps/${encodeURIComponent(app)}/${on ? 'disable' : 'enable'}` });
      if (response.success) {
        frm.msgprint(response.message.message);
        window.baobab?.reload();
      }
    });
    return false; // A server command, not a form save.
  }, on ? 'danger' : 'primary', false);
});
