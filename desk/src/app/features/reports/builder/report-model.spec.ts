import { ReportColumn, ReportField, fromSaved, toFilters, toQuery, totalsFor } from './report-model';

const fields: ReportField[] = [
  { fieldname: 'status', label: 'Status', fieldtype: 'Select', options: 'Open\nDone' },
  { fieldname: 'hours', label: 'Hours', fieldtype: 'Float' },
  { fieldname: 'due_date', label: 'Due Date', fieldtype: 'Date' },
  { fieldname: 'project', label: 'Project', fieldtype: 'Link', options: 'Project' }
];

function column(change: Partial<ReportColumn>): ReportColumn {
  return { id: 'c1', expression: 'status', label: 'Status', aggregate: '', fieldtype: 'Select', part: '', group: true, ...change };
}

describe('report model', () => {
  it('keeps a plain column as its field, with no extra name', () => {
    expect(toQuery({ columns: [column({})], order: null, conditions: [], asks: [] }, fields))
      .toEqual({ columns: [{ expression: 'status' }] });
  });

  it('groups by the columns marked, by their names, once a column has a total', () => {
    const query = toQuery({
      columns: [
        column({}),
        column({ id: 'c2', expression: 'project.region', label: 'Region', fieldtype: 'Data', group: false }),
        column({ id: 'c3', expression: 'hours', label: 'Total hours', aggregate: 'sum', fieldtype: 'Float' })
      ], order: { column: 'c3', descending: true }, conditions: [], asks: []
    }, fields);
    expect(query['group_by']).toEqual(['status']);
    expect(query['order_by']).toEqual([{ column: 'total_hours', descending: true }]);
    expect((query['columns'] as unknown[])[2]).toEqual({ expression: 'hours', aggregate: 'sum', as: 'total_hours' });
  });

  it('writes a date part as a function and reads it back as the same column', () => {
    const draft = { columns: [column({ expression: 'due_date', label: 'Due month', fieldtype: 'Date', part: 'month' as const }),
      column({ id: 'c2', expression: '', label: 'Records', aggregate: 'count' as const, fieldtype: 'Int' })], order: null, conditions: [], asks: [] };
    const query = toQuery(draft, fields);
    expect((query['columns'] as unknown[])[0]).toEqual({ expression: 'month(due_date)', as: 'due_month' });
    const read = fromSaved(query, [], fields);
    expect(read.columns[0]).toMatchObject({ expression: 'due_date', part: 'month', fieldtype: 'Date', label: 'Due month', group: true });
    expect(read.columns[1]).toMatchObject({ aggregate: 'count', group: false });
  });

  it('keeps the order on a column whose heading changed', () => {
    const read = fromSaved({ columns: [{ expression: 'hours', aggregate: 'sum', as: 'hours_total' }], order_by: [{ column: 'hours_total', descending: true }] }, [], fields);
    read.columns[0].label = 'Hours spent';
    expect(toQuery(read, fields)['order_by']).toEqual([{ column: 'hours_spent', descending: true }]);
  });

  it('reads a formula as a formula, and names two columns apart', () => {
    const read = fromSaved({ columns: [{ expression: 'hours * 2', as: 'double' }, { expression: 'hours * 3', as: 'double' }] }, [], fields);
    expect(read.columns[0].fieldtype).toBe('Formula');
    expect((toQuery(read, fields)['columns'] as Array<Record<string, unknown>>).map(c => c['as'])).toEqual(['double', 'double_2']);
  });

  it('leaves out conditions without a value, and splits "is one of"', () => {
    const query = toQuery({ columns: [column({})], order: null, asks: [], conditions: [
      { field: 'status', op: 'in', value: 'Open, Done' }, { field: 'hours', op: '>', value: '' }, { field: 'project', op: 'is', value: 'set' }
    ] }, fields);
    expect(query['filters']).toEqual([['status', 'in', ['Open', 'Done']], ['project', 'is', 'set']]);
  });

  it('names filters people fill in from their labels, uniquely', () => {
    const asks = [
      { field: 'due_date', label: 'Due from', operator: '>=', fieldtype: 'Date', options: '', required: true, default: '@today-30' },
      { field: 'project.due_date', label: 'Due from', operator: '>=', fieldtype: 'Date', options: '', required: false, default: '' }
    ];
    expect(toFilters(asks).map(filter => filter['fieldname'])).toEqual(['due_from', 'due_from_2']);
    expect(toFilters(asks)[0]).toMatchObject({ required: true, default: '@today-30' });
  });

  it('offers sums only on numbers', () => {
    expect(totalsFor(column({})).map(total => total.value)).not.toContain('sum');
    expect(totalsFor(column({ expression: 'hours', fieldtype: 'Float' })).map(total => total.value)).toContain('sum');
  });

  it('keeps everything a saved query holds when the builder opens and saves it', () => {
    const assignment: ReportField[] = [
      { fieldname: 'person', label: 'Person', fieldtype: 'Link', options: 'User' },
      { fieldname: 'unit', label: 'Unit', fieldtype: 'Link', options: 'OrganizationUnit' },
      { fieldname: 'from_date', label: 'From', fieldtype: 'Date' }, { fieldname: 'to_date', label: 'To', fieldtype: 'Date' },
      { fieldname: 'is_acting', label: 'Acting', fieldtype: 'Check' }
    ];
    const saved = {
      columns: [{ as: 'unit', expression: 'unit.unit_name' }, { as: 'people', expression: 'person', aggregate: 'count_distinct' },
        { as: 'assignments', aggregate: 'count' }],
      group_by: ['unit'], order_by: [{ column: 'people', descending: true }],
      filters: [['from_date', '<=', '@today'], ['to_date', 'empty or >', '@today'],
        ['any of', [['is_acting', '=', true], ['to_date', 'is', 'set']]]]
    };
    const asks = [{ fieldname: 'unit', label: 'Unit and below', fieldtype: 'Link', options: 'OrganizationUnit', field: 'unit', operator: 'under or self' }];
    const draft = fromSaved(saved, asks, assignment);
    expect(draft.columns[1].aggregate).toBe('count_distinct');
    expect(draft.conditions.map(condition => condition.op)).toEqual(['<=', 'empty or >']);
    expect(draft.asks[0].operator).toBe('descendant of or self');
    const written = toQuery(draft, assignment);
    expect(written['filters']).toEqual(saved.filters);
    expect((written['columns'] as unknown[])[1]).toEqual({ as: 'people', expression: 'person', aggregate: 'count_distinct' });
    expect(toFilters(draft.asks)[0]).toMatchObject({ field: 'unit', operator: 'descendant of or self' });
  });

  it('reads the short names a saved query may use', () => {
    const read = fromSaved({ cols: [{ expr: 'status' }, { as: 'total_hours', expr: 'hours', aggr: 'sum' }], group: ['status'],
      order: [{ col: 'total_hours', desc: true }] }, [{ fn: 'from', label: 'From', ft: 'Date', field: 'due_date', op: '>=', default: '@T-7' }], fields);
    expect(read.columns.map(column => [column.expression, column.aggregate])).toEqual([['status', ''], ['hours', 'sum']]);
    expect(read.order).toEqual({ column: 'c2', descending: true });
    expect(read.asks[0]).toMatchObject({ field: 'due_date', operator: '>=', fieldtype: 'Date', default: '@T-7' });
  });
});
