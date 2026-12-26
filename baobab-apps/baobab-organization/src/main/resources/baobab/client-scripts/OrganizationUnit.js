// People: who works in this unit now, and what they hold. Includes units below it when asked.

function addPeople(frm) {
  if (frm.is_new()) return;
  frm.add_custom_button('People', async () => {
    const below = frm.get_value('is_group') ? await frm.prompt([
      { id: 'people-below', fieldname: 'below', fieldtype: 'Check', label: 'Include units below', default: 1 }
    ], undefined, 'People') : { below: 0 };
    if (!below) return false;
    const response = await frm.call({
      method: '/api/organization/people', type: 'GET',
      args: { unit: frm.metadata.document_name, below: !!below.below, limit: 200 }
    });
    if (!response.success) return false;
    const people = response.message ?? [];
    if (!people.length) {
      frm.msgprint('Nobody is assigned here now.', 'info');
      return false;
    }
    const lines = people.map(person => [person.email, person.responsibility && `${person.acting ? 'Acting ' : ''}${person.responsibility}`]
      .filter(Boolean).join(' · '));
    frm.msgprint(`${people.length}${people.length === 200 ? '+' : ''} ${people.length === 1 ? 'person' : 'people'}:\n${lines.join('\n')}`, 'info');
    return false;
  }, 'secondary', false);
}

frm.on('refresh', (_value, frm) => addPeople(frm));
