/**
 * The report builder's model: what a Query report is made of, and how it is read from and written to the Report
 * record's Columns JSON (the same shape POST /api/query takes) and Filters list. Plain functions, no Angular, so the
 * form, the builder and the assistant all edit one definition and the round trip is tested on its own.
 */

/** A field the current user may report on, as GET /api/reports/fields/{type} gives it. */
export interface ReportField {
  fieldname: string;
  label: string;
  fieldtype: string;
  options?: string | null;
}

export type Aggregate = '' | 'sum' | 'count' | 'count_distinct' | 'avg' | 'min' | 'max';

/** How a date column is shown: as it is, or as its year, month or day. */
export type DatePart = '' | 'year' | 'month' | 'day';

/** A column: a field (or a linked record's field) or a formula, its heading, its total and, for dates, its part. */
export interface ReportColumn {
  /** Kept by the builder only, so the order can name a column whose heading changes. */
  id: string;
  /** The field path (`customer.region`) or the formula, without a date part. */
  expression: string;
  label: string;
  aggregate: Aggregate;
  fieldtype: string;
  part: DatePart;
  /** Rows are grouped by this column. Only meaningful while some column has a total. */
  group: boolean;
}

/** A condition every row must meet, fixed in the report. */
export interface ReportCondition {
  field: string;
  op: string;
  value: string;
}

/** A filter people fill in when they open the report. */
export interface ReportAsk {
  field: string;
  label: string;
  operator: string;
  fieldtype: string;
  options: string;
  required: boolean;
  default: string;
}

export interface ReportOrder {
  /** The id of the column rows are sorted by. */
  column: string;
  descending: boolean;
}

/** Everything the builder edits apart from the title. */
export interface ReportDraft {
  columns: ReportColumn[];
  order: ReportOrder | null;
  conditions: ReportCondition[];
  asks: ReportAsk[];
  /** Saved conditions the builder doesn't edit, such as {@code ["any of", [...]]}: written back as they were. */
  kept?: unknown[];
}

export const OPERATORS = [
  { value: '=', label: 'is' }, { value: '!=', label: 'is not' }, { value: '>', label: 'after / more than' },
  { value: '>=', label: 'on or after / at least' }, { value: '<', label: 'before / less than' },
  { value: '<=', label: 'on or before / at most' }, { value: 'like', label: 'contains' }, { value: 'in', label: 'is one of' },
  { value: 'is', label: 'is set / not set' }, { value: 'empty or >', label: 'empty, or after' },
  { value: 'empty or >=', label: 'empty, or on or after' }, { value: 'descendant of', label: 'under' },
  { value: 'descendant of or self', label: 'under, or itself' }
];

/** How queries and reports may also spell an operator, read as the builder's own. */
const SPELLINGS: Record<string, string> = { 'under': 'descendant of', 'under or self': 'descendant of or self' };

function operator(saved: unknown, fallback = '='): string {
  const text = String(saved ?? '').trim().toLowerCase();
  return SPELLINGS[text] ?? (text || fallback);
}

export const TOTALS: Array<{ value: Aggregate; label: string; numeric: boolean }> = [
  { value: '', label: 'No total', numeric: false }, { value: 'sum', label: 'Sum', numeric: true },
  { value: 'avg', label: 'Average', numeric: true }, { value: 'min', label: 'Lowest', numeric: false },
  { value: 'max', label: 'Highest', numeric: false }, { value: 'count', label: 'Count', numeric: false },
  { value: 'count_distinct', label: 'Count different', numeric: false }
];

export const DATE_PARTS: Array<{ value: DatePart; label: string }> = [
  { value: '', label: 'Date' }, { value: 'year', label: 'Year' }, { value: 'month', label: 'Month (1–12)' }, { value: 'day', label: 'Day of month' }
];

/** The functions a formula may use, as QueryFormula on the server accepts them, with an example to insert. */
export const FORMULA_FUNCTIONS = [
  { name: 'if', insert: 'if(condition, then, otherwise)', hint: 'One value or another' },
  { name: 'coalesce', insert: 'coalesce(field, 0)', hint: 'The first value that is set' },
  { name: 'round', insert: 'round(value, 2)', hint: 'Round to some decimals' },
  { name: 'abs', insert: 'abs(value)', hint: 'Without its sign' },
  { name: 'concat', insert: 'concat(a, " ", b)', hint: 'Join text' },
  { name: 'lower', insert: 'lower(text)', hint: 'Lower case' },
  { name: 'upper', insert: 'upper(text)', hint: 'Upper case' },
  { name: 'year', insert: 'year(date)', hint: 'Year of a date' },
  { name: 'month', insert: 'month(date)', hint: 'Month of a date' },
  { name: 'day', insert: 'day(date)', hint: 'Day of a date' }
];

export const NUMERIC = ['Int', 'Float', 'Currency', 'Percent', 'Duration'];
export const DATES = ['Date', 'Datetime'];
const FIELD_PATH = /^[a-z_][a-z0-9_]*(\.[a-z_][a-z0-9_]*){0,3}$/i;
const PART_CALL = /^(year|month|day)\(([a-z_][a-z0-9_]*(?:\.[a-z_][a-z0-9_]*){0,3})\)$/i;

/** A new column id, unique within the draft. */
export function newColumnId(columns: ReportColumn[]): string {
  let n = columns.length + 1;
  while (columns.some(column => column.id === `c${n}`)) n++;
  return `c${n}`;
}

export function emptyDraft(): ReportDraft {
  return { columns: [], order: null, conditions: [], asks: [] };
}

/** Whether the report sums rows up: once any column has a total. */
export function summarises(columns: ReportColumn[]): boolean {
  return columns.some(column => column.aggregate);
}

/** What a column reads: its field or formula, wrapped in its date part. */
export function expressionOf(column: ReportColumn): string {
  return column.part && column.expression ? `${column.part}(${column.expression})` : column.expression;
}

/** A column's name in the rows: its heading as a name for totals and changed headings, otherwise what it reads. */
export function columnName(column: ReportColumn, fields: ReportField[]): string {
  if (column.aggregate) return slug(column.label) || column.aggregate;
  const plain = fields.find(field => field.fieldname === column.expression)?.label ?? column.expression;
  return column.part || column.fieldtype === 'Formula' || slug(column.label) !== slug(plain) ? slug(column.label) || 'column' : column.expression;
}

/** The totals a column may have, by what it holds. */
export function totalsFor(column: ReportColumn): typeof TOTALS {
  if (column.fieldtype === 'Formula' || column.part) return TOTALS;
  if (!column.expression) return TOTALS.filter(total => total.value === 'count');
  return TOTALS.filter(total => !total.numeric || NUMERIC.includes(column.fieldtype));
}

/** The Columns JSON the Report record keeps. */
export function toQuery(draft: ReportDraft, fields: ReportField[]): Record<string, unknown> {
  const names = uniqueNames(draft.columns.map(column => columnName(column, fields)));
  const columns = draft.columns.map((column, index) => {
    const out: Record<string, unknown> = {};
    const expression = expressionOf(column);
    if (expression) out['expression'] = expression;
    if (column.aggregate) out['aggregate'] = column.aggregate;
    if (names[index] !== expression) out['as'] = names[index];
    return out;
  });
  const spec: Record<string, unknown> = { columns };
  if (summarises(draft.columns)) {
    spec['group_by'] = draft.columns.map((column, index) => !column.aggregate && column.group ? names[index] : null)
      .filter((name): name is string => !!name);
  }
  const ordered = draft.order ? draft.columns.findIndex(column => column.id === draft.order!.column) : -1;
  if (ordered >= 0) spec['order_by'] = [{ column: names[ordered], descending: draft.order!.descending }];
  const conditions = draft.conditions.filter(condition => condition.field && (condition.value !== '' || condition.op === 'is'))
    .map(condition => [condition.field, condition.op, condition.op === 'in' ? condition.value.split(',').map(part => part.trim()) : condition.value]);
  const all = [...conditions, ...(draft.kept ?? [])];
  if (all.length) spec['filters'] = all;
  return spec;
}

/** The Filters list the Report record keeps: what people fill in. */
export function toFilters(asks: ReportAsk[]): Array<Record<string, unknown>> {
  const names = uniqueNames(asks.map(ask => slug(ask.label) || ask.field.replace(/\./g, '_')));
  return asks.map((ask, index) => {
    const out: Record<string, unknown> = { fieldname: names[index], label: ask.label, fieldtype: ask.fieldtype, field: ask.field, operator: ask.operator };
    if (ask.options) out['options'] = ask.options;
    if (ask.required) out['required'] = true;
    if (ask.default) out['default'] = ask.default;
    return out;
  });
}

/** Reads a saved Columns JSON and Filters list back into a draft. */
export function fromSaved(query: any, filters: any, fields: ReportField[]): ReportDraft {
  const byName = new Map(fields.map(field => [field.fieldname, field]));
  const groupBy = query?.group_by ?? query?.group;
  const grouped = Array.isArray(groupBy) ? new Set<string>(groupBy.map(String)) : null;
  const names: string[] = [];
  const columns: ReportColumn[] = (query?.columns ?? query?.cols ?? []).map((saved: any, index: number) => {
    const read = String(saved.expression ?? saved.expr ?? '');
    const call = PART_CALL.exec(read);
    const expression = call ? call[2] : read;
    const part = (call ? call[1].toLowerCase() : '') as DatePart;
    const field = byName.get(expression);
    const aggregate = String(saved.aggregate ?? saved.aggr ?? saved.agg ?? '').toLowerCase() as Aggregate;
    const name = String(saved.as ?? read);
    names.push(name);
    return {
      id: `c${index + 1}`, expression, part, aggregate,
      label: saved.as && saved.as !== read ? humanize(String(saved.as)) : field?.label ?? humanize(expression || 'count'),
      // Neither a field nor a linked record's field (customer.region): a formula, shown so it can be changed.
      fieldtype: field?.fieldtype ?? (expression && !FIELD_PATH.test(expression) ? 'Formula' : aggregate ? 'Float' : 'Data'),
      group: !aggregate && (grouped ? grouped.has(name) || grouped.has(read) : true)
    };
  });
  const savedOrder = (query?.order_by ?? query?.order ?? [])[0];
  const orderColumn = savedOrder?.column ?? savedOrder?.col;
  const orderAt = orderColumn ? names.indexOf(String(orderColumn)) : -1;
  const order = orderAt >= 0 ? { column: columns[orderAt].id, descending: !!(savedOrder.descending ?? savedOrder.desc) } : null;
  const saved: unknown[] = Array.isArray(query?.filters) ? query.filters : [];
  const editable = (row: unknown): row is unknown[] => Array.isArray(row) && row.length === 3 && typeof row[0] === 'string';
  const conditions = saved.filter(editable)
    .map(row => ({ field: String(row[0] ?? ''), op: operator(row[1]), value: valueText(row[2]) }));
  const kept = saved.filter(row => !editable(row));
  const asks = (Array.isArray(filters) ? filters : []).map((filter: any) => ({
    field: String(filter.field || filter.fieldname || filter.fn || ''), label: String(filter.label || humanize(String(filter.fieldname ?? filter.fn ?? ''))),
    operator: operator(filter.operator ?? filter.op), fieldtype: String(filter.fieldtype || filter.ft || filter.type || 'Data'), options: String(filter.options ?? ''),
    required: !!filter.required, default: filter.default === undefined || filter.default === null ? '' : String(filter.default)
  }));
  return kept.length ? { columns, order, conditions, asks, kept } : { columns, order, conditions, asks };
}

export function parse(value: unknown): any {
  if (value === null || value === undefined || value === '') return null;
  if (typeof value !== 'string') return value;
  try { return JSON.parse(value); } catch { return null; }
}

export function slug(text: string): string {
  return text.toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^_+|_+$/g, '').slice(0, 60);
}

export function humanize(name: string): string {
  return name.replace(/[._]+/g, ' ').replace(/^./, first => first.toUpperCase());
}

function valueText(value: unknown): string {
  if (value === null || value === undefined) return '';
  return Array.isArray(value) ? value.join(', ') : String(value);
}

function uniqueNames(names: string[]): string[] {
  const seen = new Set<string>();
  return names.map(name => {
    let unique = name;
    for (let n = 2; seen.has(unique); n++) unique = `${name}_${n}`;
    seen.add(unique);
    return unique;
  });
}
