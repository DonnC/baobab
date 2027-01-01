// People: opens the Assignment list for this unit and every unit below it, as an ordinary filtered list.

async function openPeople(frm) {
  // The list filter names the unit by id, so its chip can show the unit's title.
  const found = await frm.call({
    method: '/api/document/OrganizationUnit', type: 'GET',
    args: { filters: JSON.stringify([['name', '=', frm.metadata.document_name]]), fields: 'id', limit: 1 }
  });
  const unit = found.success && Array.isArray(found.message) ? found.message[0]?.id : null;
  if (!unit) return;
  const url = new URL('desk/app/Assignment', document.baseURI);
  // People there now, as the People numbers count them; clear the date filters to see history.
  url.searchParams.set('filters', JSON.stringify([['unit', 'descendant of or self', unit],
    ['from_date', '<=', '@today'], ['to_date', 'empty or >', '@today']]));
  // Desk follows the browser's history, so this opens the list without reloading the page.
  window.history.pushState(null, '', url.pathname + url.search);
  window.dispatchEvent(new PopStateEvent('popstate', { state: null }));
}

frm.on('refresh', (_value, frm) => {
  if (frm.is_new()) return;
  frm.add_custom_button('People', () => {
    void openPeople(frm);
    return false;
  }, 'secondary', false);
});
