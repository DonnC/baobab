// Ships with Baobab; only contributor mode can change it.
// Housekeeping applies to the whole site, so only the main workspace's values count: other workspaces don't see it.

frm.on('refresh', (_value, frm) => {
  const workspace = frm.metadata?.tenant?.id;
  frm.set_step_hidden('system-settings-tab-housekeeping', !!workspace && workspace !== 'default');
});
