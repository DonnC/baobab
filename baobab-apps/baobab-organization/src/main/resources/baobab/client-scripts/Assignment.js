// Transfer: ends this assignment the day before the chosen date and starts the same one in another unit from it.
// Both saves follow the usual Assignment rules, together, so nothing half-done is left behind.

function addTransfer(frm) {
  const canWrite = frm.metadata.permissions?.documents?.Assignment?.write ?? false;
  if (frm.is_new() || frm.metadata.read_only || !canWrite || frm.get_value('to_date')) return;
  frm.add_custom_button('Transfer', async () => {
    const values = await frm.prompt([
      { id: 'transfer-unit', fieldname: 'unit', fieldtype: 'Link', options: 'OrganizationUnit', label: 'New unit', mandatory: true },
      { id: 'transfer-from', fieldname: 'from', fieldtype: 'Date', label: 'From', mandatory: true, default: new Date().toISOString().slice(0, 10) }
    ], undefined, 'Transfer');
    if (!values?.unit) return false;
    const response = await frm.call({
      method: '/api/organization/transfer',
      args: { assignment: frm.metadata.document_name, unit: values.unit, from: values.from },
      freeze: true, freeze_message: 'Transferring'
    });
    if (response.success) frm.msgprint(`Transferred. The new assignment is ${response.message.assignment}.`, 'success');
    return false; // Saved on the server; not a form save.
  }, 'secondary', false);
}

frm.on('refresh', (_value, frm) => addTransfer(frm));
