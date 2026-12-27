// Ships with Baobab; only contributor mode can change it.
// The guided editor: dropdowns from one narrow read (/api/workflow/editor/options), step names from the Steps table,
// the route drawn from the saved definition, Test route on the saved draft, Edit a copy of a live one, and Publish, Disable and Enable.

const lines = items => items.map(item => item.value === item.label ? item.value : `${item.value} | ${item.label}`).join('\n');
const escape = text => String(text ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const NUMBERS = ['int', 'float', 'currency', 'percent'];
let options = { document_types: [], roles: [], fields: [], rules: {} };

// Publish, Disable and Enable act on the saved workflow straight away, then reload it so the status, version and
// buttons are what was saved. When another workflow is published for the same document, publishing offers to
// disable that one in the same step.
function statusButton(frm, label, to, message, type) {
  frm.add_custom_button(label, () => new Promise(resolve => {
    frm.confirm(message, async () => { resolve(false); await changeStatus(frm, to, false); }, () => resolve(false));
  }), type, false);
}

// Publishing says what goes out with it: another workflow on the same document (offered to disable in the same
// step), or the live version of this workflow, which this one replaces while waiting requests stay on it.
async function publish(frm) {
  const document = frm.get_value('document_type');
  const name = frm.get_value('workflow_name');
  const live = await window.baobab?.get_list('Workflow', 2, 0, { filters: [
    ['document_type', '=', document], ['status', '=', 'Published']] }) ?? [];
  const other = live.find(row => row.workflow_name !== name);
  if (other)
    return frm.confirm(`"${other.workflow_name}" is the published workflow for ${document}. Disable it and publish this one? `
      + 'Requests already in it finish on it, and you can enable it again later.', () => changeStatus(frm, 'Published', true));
  const older = live.find(row => row.workflow_name === name);
  const message = older
    ? `Publish this as the new version of "${name}"? It replaces version ${older.workflow_version}, which is live now. `
      + `Requests already waiting stay on version ${older.workflow_version}; new ones start this version.`
    : `Publish this workflow? It is checked in full, and new ${document} records start it straight away.`;
  return frm.confirm(message, () => changeStatus(frm, 'Published', false));
}

async function changeStatus(frm, to, replace) {
  const name = encodeURIComponent(frm.metadata.document_name);
  const response = await frm.call({ method: `/api/workflow/editor/${name}/status`, args: { status: to, replace }, freeze: true });
  if (!response.success) return;
  const off = response.message?.disabled;
  window.baobab?.notify(off ? `"${off}" is disabled and this workflow is published.` : `Workflow ${to === 'Published' ? 'published' : 'disabled'}.`);
  window.baobab?.reload?.();
}

/** The guided Moves table's field conditions, all of which must hold: when_field, when_field_2, when_field_3. */
const CONDITIONS = ['', '_2', '_3'];

/**
 * A new final step gets a first guess at how it ends, from its name, which the person sees and can change. Saving
 * never guesses: a final step without Ends as is refused, since a name like "Denied" may mean either.
 */
function suggestOutcomes(frm) {
  const rows = frm.get_value('steps') ?? [];
  if (!rows.some(row => row.kind === 'Final' && !row.outcome)) return;
  frm.set_value('steps', rows.map(row => row.kind === 'Final' && !row.outcome
    ? { ...row, outcome: /reject|declin|cancel|denied|withdraw|fail|not /i.test(row.step_name ?? '') ? 'Rejected' : 'Approved' } : row));
}

async function loadOptions(frm) {
  const document = frm.get_value('document_type');
  const response = await frm.call({ method: '/api/workflow/editor/options', type: 'GET', args: document ? { document } : {} });
  if (!response.success) return;
  options = response.message;
  const types = options.document_types.map(type => ({ value: type.name, label: type.label }));
  if (document && !types.some(type => type.value === document)) types.unshift({ value: document, label: document });
  frm.set_df_property('document_type', 'options', lines(types));
  const fields = options.fields.map(field => ({ value: field.fieldname, label: field.label }));
  frm.set_df_property('steps', 'options', lines(fields), 'editable_fields');
  for (const suffix of CONDITIONS) frm.set_df_property('moves', 'options', lines(fields), `when_field${suffix}`);
  // App rules show by their label, with the name kept as the value the definition stores.
  const named = kind => lines((options.rules[kind] ?? []).map(rule => ({ value: rule, label: options.rule_help?.[rule]?.label || rule })));
  frm.set_df_property('moves', 'options', named('conditions'), 'when_rule');
  frm.set_df_property('moves', 'options', named('checks'), 'check_rule');
  frm.set_df_property('approvers', 'options', named('scopes'), 'scope');
  // Rules by what they say ("Review Committee of Head Office"), alphabetically; the name stays the stored value.
  const approverRules = (options.rules.approvers ?? []).map(rule => ({ value: rule, label: options.rule_help?.[rule]?.label || rule }))
    .sort((a, b) => a.label.localeCompare(b.label));
  const people = options.fields.filter(field => field.fieldtype === 'link' && field.options === 'User')
    .map(field => ({ value: `field:${field.fieldname}`, label: `Field · ${field.label}` }));
  const who = [
    { value: 'manager:maker', label: "Manager · the maker's manager" },
    ...options.roles.map(role => ({ value: `role:${role}`, label: `Role · ${role}` })),
    ...people,
    ...people.map(person => ({ value: `manager:${person.value.slice(6)}`, label: `Manager · of ${person.label.slice(8)}` })),
    ...approverRules.map(rule => ({ value: `rule:${rule.value}`, label: `App rule · ${rule.label}` }))
  ];
  // A value no longer offered (a copied workflow whose field was removed) still shows, marked, so it can be changed.
  const offered = new Set(who.map(option => option.value));
  const missing = [...(frm.get_value('approvers') ?? []).map(row => row.who), ...(frm.get_value('steps') ?? []).map(row => row.escalate_to)]
    .filter(value => value && !offered.has(value));
  for (const value of new Set(missing)) who.push({ value, label: `Missing · ${value} (choose again)` });
  frm.set_df_property('approvers', 'options', lines(who), 'who');
  frm.set_df_property('steps', 'options', lines(who), 'escalate_to');
  // The pickers behind "Approved by" and "If overdue, also ask": one list per kind, shown by the type chosen.
  const roles = lines(options.roles.map(role => ({ value: role, label: role })));
  const fieldsWithPeople = lines(people.map(person => ({ value: person.value.slice(6), label: person.label.slice(8) })));
  const managers = lines([{ value: 'maker', label: 'The person who started the request' },
    ...people.map(person => ({ value: person.value.slice(6), label: `The person in ${person.label.slice(8)}` }))]);
  const rules = lines(approverRules);
  for (const [table, prefix] of [['approvers', 'who'], ['steps', 'escalate']]) {
    frm.set_df_property(table, 'options', roles, `${prefix}_role`);
    frm.set_df_property(table, 'options', fieldsWithPeople, `${prefix}_field`);
    frm.set_df_property(table, 'options', managers, `${prefix}_manager`);
    frm.set_df_property(table, 'options', rules, `${prefix}_rule`);
  }
  showSteps(frm);
}

/** Step names from the Steps table: every step for From and To, Review steps for Approvers. */
function showSteps(frm) {
  const steps = (frm.get_value('steps') ?? []).filter(row => row.step_name);
  frm.set_df_property('approvers', 'options', lines(steps.filter(row => row.kind === 'Review').map(row => ({ value: row.step_name, label: row.step_name }))), 'step');
  const all = lines(steps.map(row => ({ value: row.step_name, label: row.step_name })));
  frm.set_df_property('moves', 'options', all, 'from_steps');
  frm.set_df_property('moves', 'options', all, 'to_step');
  showOverdueButtons(frm);
}

/** If overdue, press: the buttons on review steps, except approving, which Baobab never does on its own. */
function showOverdueButtons(frm) {
  const reviews = new Set((frm.get_value('steps') ?? []).filter(row => row.kind === 'Review').map(row => row.step_name));
  const fromReview = row => [].concat(row.from_steps ?? []).flatMap(value => String(value).split(',')).some(step => reviews.has(step.trim()));
  const actions = [...new Set((frm.get_value('moves') ?? []).filter(fromReview).map(row => row.action).filter(action => action && !/^approve/i.test(action)))];
  frm.set_df_property('steps', 'options', lines(actions.map(action => ({ value: action, label: action }))), 'overdue_action');
}

/**
 * The workflow in plain words, as the server wrote it on save: each step with what happens there, its buttons as
 * "When ... , it moves to ...", then the things worth checking. One source for the form, the builder and the assistant.
 */
function showRoute(frm, tried = '') {
  const lines = String(frm.get_value('route') ?? '').split('\n').filter(line => line.trim());
  if (!lines.length) { frm.set_df_property('route_view', 'options', '<p>Add steps and buttons, then save to see the workflow in words.</p>'); return; }
  const checks = lines.filter(line => line.startsWith('Check: ')).map(line => `<li>${escape(line.slice(7))}</li>`).join('');
  let html = '', open = false;
  for (const line of lines.filter(line => !line.startsWith('Check: '))) {
    if (line.startsWith('  ')) { html += `${open ? '' : '<ul>'}<li>${escape(line.trim())}</li>`; open = true; continue; }
    if (open) { html += '</ul>'; open = false; }
    const colon = line.indexOf(':');
    html += `${html ? '</li>' : ''}<li><b>${escape(line.slice(0, colon))}</b>${escape(line.slice(colon))}`;
  }
  html += `${open ? '</ul>' : ''}</li>`;
  const warn = checks ? `<div style="margin-top:.75rem;padding:.5rem .75rem;border:1px solid #fde68a;border-radius:.5rem;background:#fffbeb"><b>Worth checking</b> (these do not stop publishing):<ul>${checks}</ul></div>` : '';
  frm.set_df_property('route_view', 'options', `${tried}<ol>${html}</ol>${warn}`);
}

/**
 * Starts a new workflow in the builder: asks only what a first draft needs (its name, the document and who approves),
 * saves a starter draft of Draft, Review, Approved and Rejected with Submit, Approve and Reject, and opens it there.
 */
// Child rows carry the record they were copied from; a new draft gets rows of its own.
const ROW_KEEP_OUT = ['id', 'name', 'parent', 'parent_type', 'parentfield', 'idx', 'owner', 'created_by', 'created_at', 'modified_by', 'modified_at', 'version'];
const fresh = rows => (rows ?? []).map(row => Object.fromEntries(Object.entries(row).filter(([key]) => !ROW_KEEP_OUT.includes(key))));

/** A copy that already has steps is saved as it is, as a draft, and opened in the builder; nothing is asked. */
async function openCopyInBuilder(frm) {
  const response = await frm.call({ method: '/api/document/Workflow', type: 'POST', freeze: true, args: {
    workflow_name: frm.get_value('workflow_name'), document_type: frm.get_value('document_type'),
    description: frm.get_value('description'), editor: frm.get_value('editor') || 'Guided', status: 'Draft',
    definition: frm.get_value('editor') === 'JSON' ? frm.get_value('definition') : undefined,
    steps: fresh(frm.get_value('steps')), approvers: fresh(frm.get_value('approvers')), moves: fresh(frm.get_value('moves')),
    layout: frm.get_value('layout') } });
  const name = response.message?.name ?? response.message?.data?.name;
  if (response.success && name) window.baobab?.go_to(`/desk/workflows/builder/${encodeURIComponent(name)}`);
}

async function startInBuilder(frm) {
  if ((frm.get_value('steps') ?? []).length || frm.get_value('definition')) return openCopyInBuilder(frm);
  const roles = options.roles.map(role => ({ value: role, label: role }));
  const fields = [
    { fieldname: 'workflow_name', label: 'Name', fieldtype: 'Data', mandatory: 1, default: frm.get_value('workflow_name') ?? '', placeholder: 'Loan Approval' },
    { fieldname: 'document_type', label: 'Document', fieldtype: 'Select', mandatory: 1, default: frm.get_value('document_type') ?? '',
      options: lines(options.document_types.map(type => ({ value: type.name, label: type.label }))), description: 'The document whose requests this workflow routes.' },
    { fieldname: 'role', label: 'Who approves', fieldtype: 'Select', mandatory: 1, options: lines(roles),
      description: 'Everyone with this role may approve. You can change it and add more steps in the builder.' }
  ];
  frm.prompt(fields, async values => {
    const response = await frm.call({ method: '/api/document/Workflow', type: 'POST', args: {
      workflow_name: values.workflow_name, document_type: values.document_type, editor: 'Guided', status: 'Draft',
      steps: [{ step_name: 'Draft', kind: 'Draft' }, { step_name: 'Review', kind: 'Review' },
        { step_name: 'Approved', kind: 'Final', outcome: 'Approved' }, { step_name: 'Rejected', kind: 'Final', outcome: 'Rejected' }],
      approvers: [{ step: 'Review', who_type: 'Role', who_role: values.role, how_many: '1' }],
      moves: [{ from_steps: ['Draft'], to_step: 'Review', action: 'Submit' },
        { from_steps: ['Review'], to_step: 'Approved', action: 'Approve' },
        { from_steps: ['Review'], to_step: 'Rejected', action: 'Reject', needs_reason: 1 }]
    } });
    const name = response.message?.name ?? response.message?.data?.name;
    if (response.success && name) window.baobab?.go_to(`/desk/workflows/builder/${encodeURIComponent(name)}`);
  }, 'Start a workflow in the builder');
}

/** A draft of the next version with the same name, steps and layout, opened on its form. */
async function editCopy(frm) {
  const json = frm.get_value('editor') === 'JSON';
  const strip = rows => (rows ?? []).map(row => Object.fromEntries(Object.entries(row).filter(([key]) => !['id', 'name', 'idx', 'parent', 'parent_id', 'version'].includes(key))));
  const response = await frm.call({ method: '/api/document/Workflow', type: 'POST', args: {
    workflow_name: frm.get_value('workflow_name'), document_type: frm.get_value('document_type'), description: frm.get_value('description'),
    status: 'Draft', editor: frm.get_value('editor') ?? 'Guided', layout: frm.get_value('layout'),
    ...(json ? { definition: frm.get_value('definition') }
      : { steps: strip(frm.get_value('steps')), approvers: strip(frm.get_value('approvers')), moves: strip(frm.get_value('moves')) })
  } });
  if (!response.success) {
    frm.msgprint(response.details?.detail ?? response.error ?? 'Could not copy it.', 'error');
    return;
  }
  const copy = response.message ?? {};
  window.baobab?.go_to(`/desk/app/Workflow/${encodeURIComponent(copy.name ?? copy.id)}`);
}

async function tryIt(frm) {
  const names = [...new Set((frm.get_value('moves') ?? []).flatMap(row => CONDITIONS.map(suffix => row[`when_field${suffix}`])).filter(Boolean))];
  const fields = names.map(name => {
    const field = options.fields.find(entry => entry.fieldname === name);
    return { fieldname: name, label: field?.label ?? name, fieldtype: NUMBERS.includes(field?.fieldtype) ? 'Float' : 'Data' };
  });
  const run = async values => {
    // Tries what is on the form now, saved or not; saves nothing.
    const json = frm.get_value('editor') === 'JSON';
    let definition = null;
    try { definition = json ? JSON.parse(frm.get_value('definition') || 'null') : null; } catch { definition = null; }
    const response = await frm.call({ method: '/api/workflow/editor/try', type: 'POST', args: {
      workflow_name: frm.get_value('workflow_name'), document_type: frm.get_value('document_type'), description: frm.get_value('description'),
      ...(json ? { definition } : { steps: frm.get_value('steps') ?? [], approvers: frm.get_value('approvers') ?? [], moves: frm.get_value('moves') ?? [] }),
      values: values ?? {}
    } });
    if (!response.success) {
      frm.msgprint(response.details?.detail ?? response.error ?? 'Testing the route failed.', 'error');
      return;
    }
    const steps = response.message.steps.map(step => `<li><b>${escape(step.state)}</b>${step.approvers ? ' · ' + escape(step.approvers) : ''}${step.due ? ' · ' + escape(step.due) : ''}${step.note ? ` <i>${escape(step.note)}</i>` : ''}</li>`).join('');
    const given = Object.entries(values ?? {}).filter(([, value]) => value !== '' && value != null).map(([key, value]) => `${escape(key)} = ${escape(value)}`).join(', ');
    showRoute(frm, `<p><b>Test route${given ? ` (${given})` : ''}:</b> a record goes</p><ol>${steps}</ol><hr>`);
    frm.msgprint('The path is shown under Route.', 'info');
  };
  if (!fields.length) return run({});
  frm.prompt(fields, run, 'Test the route with these values');
}

frm.on('refresh', async (_value, frm) => {
  frm.clear_custom_buttons();
  showRoute(frm);
  // The visual builder draws the same workflow; it edits the tables of a guided draft and reads the rest.
  if (!frm.is_new() && frm.metadata.document_name)
    frm.add_custom_button('Builder', () => { window.baobab?.go_to(`/desk/workflows/builder/${encodeURIComponent(frm.metadata.document_name)}`); return false; }, 'secondary', false);
  // Published, disabled and shipped workflows change through a draft copy, which replaces the live version when published.
  if (!frm.is_new() && (String(frm.get_value('status') ?? 'Draft') !== 'Draft' || frm.get_value('app')))
    frm.add_custom_button('Edit a copy', () => { editCopy(frm); return false; }, 'primary', false);
  else if (frm.is_new() && !frm.metadata.read_only)
    frm.add_custom_button('Start in builder', () => { startInBuilder(frm); return false; }, 'secondary', false);
  if (frm.metadata.read_only) return;
  // A duplicate of a published, disabled or shipped workflow starts as this person's draft of the next version.
  if (frm.is_new() && (String(frm.get_value('status') ?? 'Draft') !== 'Draft' || frm.get_value('app'))) {
    frm.set_value({ status: 'Draft', app: '', workflow_version: null });
    frm.set_intro('A copy to change: it is a draft until you publish it, and then it replaces the live version.');
  }
  const status = String(frm.get_value('status') ?? 'Draft');
  const shipped = Boolean(frm.get_value('app'));
  const draft = status === 'Draft' && !shipped;
  // Guided mode writes the JSON from the tables on save; only drafts change at all.
  frm.set_df_property('definition', 'read_only', !draft || frm.get_value('editor') !== 'JSON');
  for (const field of ['editor', 'steps', 'approvers', 'moves', 'workflow_name', 'document_type', 'description'])
    frm.set_df_property(field, 'read_only', !draft);
  frm.set_df_property('status', 'read_only', true);
  frm.set_df_property('workflow_name', 'description', frm.get_value('editor') === 'JSON'
    ? 'In the JSON editor the name comes from the definition.' : 'Copies keep this name so a published copy becomes its next version.');
  if (!frm.is_new()) {
    if (frm.get_value('definition')) frm.add_custom_button('Test route', () => { tryIt(frm); return false; }, 'secondary', false);
    if (status === 'Draft') {
      frm.add_custom_button('Publish', () => { publish(frm); return false; }, 'primary', false);
    } else if (status === 'Published') {
      statusButton(frm, 'Disable', 'Disabled',
        'Disable this workflow? New records stop starting it; records already in it finish on it. You can enable it again later.', 'secondary');
    } else if (status === 'Disabled') {
      statusButton(frm, 'Enable', 'Published',
        'Enable this workflow again? Another workflow published for the same document must be disabled first.', 'primary');
    }
  }
  await loadOptions(frm);
});

frm.on('document_type', (_value, frm) => loadOptions(frm));
frm.on('steps', (_value, frm) => { suggestOutcomes(frm); showSteps(frm); });
frm.on('moves', (_value, frm) => showOverdueButtons(frm));
frm.on('editor', async (value, frm) => {
  // Switching a JSON workflow (such as a copy of a shipped one) to Guided fills the tables from it straight away,
  // or says what they cannot show and stays on JSON.
  const empty = !(frm.get_value('steps') ?? []).length && !(frm.get_value('moves') ?? []).length;
  const text = String(frm.get_value('definition') ?? '').trim();
  if (value === 'Guided' && empty && text) {
    let definition;
    try { definition = JSON.parse(text); } catch { definition = null; }
    if (!definition) {
      frm.msgprint('The JSON has a mistake, so the guided tables cannot be filled from it. Fix it first, or keep the JSON editor.', 'Guided editor');
      frm.set_value('editor', 'JSON');
      return;
    }
    const response = await frm.call({ method: '/api/workflow/editor/tables', args: { definition }, freeze: true });
    const tables = response?.message;
    if (!response?.success || !tables) return;
    if (tables.unsupported?.length) {
      frm.msgprint(`The guided tables cannot show these parts, so this workflow stays in the JSON editor:<br>• ${tables.unsupported.map(escape).join('<br>• ')}`, 'Guided editor');
      frm.set_value('editor', 'JSON');
      return;
    }
    frm.set_value({ steps: tables.steps, approvers: tables.approvers, moves: tables.moves });
  }
  frm.trigger('refresh');
});
