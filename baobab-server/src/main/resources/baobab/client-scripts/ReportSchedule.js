// Ships with Baobab; only contributor mode can change it.
// Run now sends the report to the schedule's people and roles at once, as at a scheduled time; Open report shows it.

frm.on('refresh', async (_value, frm) => {
  frm.add_custom_button('Run now', async () => {
    const name = frm.metadata.document_name;
    if (!name || frm.is_new()) { frm.msgprint('Save the schedule first, then run it.'); return false; }
    const response = await frm.call({ method: `/api/reports/schedules/${encodeURIComponent(name)}/run`, type: 'POST' });
    if (response.success) frm.msgprint('Started. Each person and role gets the file in a notification when it is ready.');
    return false;
  }, 'secondary', false);
  frm.add_custom_button('Open report', () => {
    const report = frm.get_value('report');
    if (!report) { frm.msgprint('Choose the report first.'); return false; }
    window.baobab?.go_to(`/desk/reports/${encodeURIComponent(report)}`);
    return false;
  }, 'secondary', false);
});
