import { parseSelectOptions } from 'vant-flow';

import { BaobabFieldDefinition, BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';

/** One list filter, sent to the server as a [field, operator, value] triple. */
export interface ListFilter {
  field: string;
  op: ListFilterOperator;
  value: string | string[];
}

export type ListFilterOperator = '=' | '!=' | '>' | '>=' | '<' | '<=' | 'like' | 'in' | 'is' | 'descendant of' | 'descendant of or self' | 'empty or >' | 'empty or >=';

export type ListFieldKind = 'text' | 'number' | 'date' | 'datetime' | 'select' | 'link' | 'check';

export interface ListFilterField {
  fieldname: string;
  label: string;
  kind: ListFieldKind;
  /** Select choices, or the linked document type. */
  options: string[];
  linkTo: string | null;
}

export interface ListFilterOperatorOption {
  op: ListFilterOperator;
  label: string;
}

export interface ListOrder {
  field: string;
  direction: 'asc' | 'desc';
}

const KIND_BY_TYPE: Record<string, ListFieldKind> = {
  data: 'text',
  text: 'text',
  texteditor: 'text',
  smalltext: 'text',
  longtext: 'text',
  url: 'text',
  email: 'text',
  phone: 'text',
  int: 'number',
  integer: 'number',
  float: 'number',
  currency: 'number',
  percent: 'number',
  date: 'date',
  datetime: 'datetime',
  select: 'select',
  link: 'link',
  check: 'check',
  boolean: 'check'
};

const SYSTEM_FIELDS: ListFilterField[] = [
  { fieldname: 'name', label: 'ID', kind: 'text', options: [], linkTo: null },
  { fieldname: 'owner', label: 'Owner', kind: 'text', options: [], linkTo: null },
  { fieldname: 'created_at', label: 'Created', kind: 'datetime', options: [], linkTo: null },
  { fieldname: 'modified_at', label: 'Updated', kind: 'datetime', options: [], linkTo: null }
];

const OPERATORS: Record<ListFieldKind, ListFilterOperatorOption[]> = {
  text: [
    { op: 'like', label: 'contains' },
    { op: '=', label: 'is' },
    { op: '!=', label: 'is not' },
    { op: 'is', label: 'has value' }
  ],
  number: [
    { op: '=', label: '=' },
    { op: '!=', label: '≠' },
    { op: '>', label: '>' },
    { op: '>=', label: '≥' },
    { op: '<', label: '<' },
    { op: '<=', label: '≤' },
    { op: 'is', label: 'has value' }
  ],
  date: [
    { op: '=', label: 'on' },
    { op: '>=', label: 'on or after' },
    { op: '<=', label: 'on or before' },
    { op: 'is', label: 'has value' }
  ],
  datetime: [
    { op: '>=', label: 'on or after' },
    { op: '<', label: 'before' },
    { op: 'is', label: 'has value' }
  ],
  select: [
    { op: '=', label: 'is' },
    { op: '!=', label: 'is not' },
    { op: 'in', label: 'is any of' },
    { op: 'is', label: 'has value' }
  ],
  link: [
    { op: '=', label: 'is' },
    { op: '!=', label: 'is not' },
    { op: 'is', label: 'has value' }
  ],
  check: [{ op: '=', label: 'is' }]
};

export const fieldKind = (fieldtype?: string | null): ListFieldKind | null =>
  KIND_BY_TYPE[(fieldtype ?? '').toLowerCase().replace(/[\s_-]+/g, '')] ?? null;

/** Fields a list can filter and sort by: the document's own plain fields, then the system ones. */
export const listFilterFields = (schema: BaobabResourceDefinition): ListFilterField[] => {
  const own = schema.fields
    .map(field => toFilterField(field))
    .filter((field): field is ListFilterField => field !== null);
  const ownNames = new Set(own.map(field => field.fieldname));
  return [...own, ...SYSTEM_FIELDS.filter(field => !ownNames.has(field.fieldname))];
};

/** The field a list's search box looks in: the first text field shown in the list, else the record ID. */
export const searchFieldFor = (schema: BaobabResourceDefinition): string =>
  schema.fields.find(field => field.in_list_view && field.fieldname !== 'name' && fieldKind(field.fieldtype) === 'text')
    ?.fieldname ?? 'name';

/** The filters plus a search, as one list. */
export const withSearch = (schema: BaobabResourceDefinition, filters: ListFilter[], search: string): ListFilter[] =>
  search.trim() ? [...filters, { field: searchFieldFor(schema), op: 'like', value: search.trim() }] : filters;

const toFilterField = (field: BaobabFieldDefinition): ListFilterField | null => {
  const kind = fieldKind(field.fieldtype);
  if (!kind) {
    return null;
  }
  const options = kind === 'select'
    ? parseSelectOptions(field.options).map(option => option.value)
    : [];
  return {
    fieldname: field.fieldname,
    label: field.label,
    kind,
    options,
    linkTo: kind === 'link' ? field.options?.trim() || null : null
  };
};

export const operatorsFor = (kind: ListFieldKind): ListFilterOperatorOption[] => OPERATORS[kind];

/** A filter is complete once it has the value its operator needs. */
export const isCompleteFilter = (filter: ListFilter): boolean =>
  Array.isArray(filter.value) ? filter.value.length > 0 : filter.value.trim().length > 0;

/** The server's form: `contains` becomes a like pattern. */
export const toServerFilters = (filters: ListFilter[]): Array<[string, string, string | string[]]> =>
  filters.filter(isCompleteFilter).map(filter => [
    filter.field,
    filter.op,
    filter.op === 'like' && typeof filter.value === 'string' ? `%${filter.value.trim()}%` : filter.value
  ]);

/** Filters as kept in the page address, so a filtered list survives going back and can be shared. */
export const encodeFilters = (filters: ListFilter[]): string | null => {
  const complete = filters.filter(isCompleteFilter);
  return complete.length ? JSON.stringify(complete.map(filter => [filter.field, filter.op, filter.value])) : null;
};

export const decodeFilters = (encoded: string | null): ListFilter[] => {
  if (!encoded) {
    return [];
  }
  try {
    const parsed: unknown = JSON.parse(encoded);
    if (!Array.isArray(parsed)) {
      return [];
    }
    return parsed
      .filter((entry): entry is [string, ListFilterOperator, string | string[]] =>
        Array.isArray(entry) && entry.length === 3 && typeof entry[0] === 'string' && typeof entry[1] === 'string')
      .map(([field, op, value]) => ({ field, op, value: Array.isArray(value) ? value.map(String) : String(value) }));
  } catch {
    return [];
  }
};

/** `@me` and `@today-7` in words; the server knows who and when. */
const meaning = (value: string): string => {
  const days = /^@(?:today|T)([+-]\d{1,4})?$/.exec(value);
  if (value === '@me') return 'me';
  return days ? `today${days[1] ? ` ${days[1][0]} ${days[1].slice(1)} days` : ''}` : value;
};

/** A short label for a filter chip, such as "Status is Open". */
export const describeFilter = (
  filter: ListFilter,
  field: ListFilterField | undefined,
  displayValue?: string
): string => {
  const label = field?.label ?? filter.field;
  if (filter.op === 'is') {
    return `${label} is ${filter.value === 'set' ? 'filled' : 'empty'}`;
  }
  if (filter.op === 'empty or >' || filter.op === 'empty or >=') {
    const value = displayValue ?? (Array.isArray(filter.value) ? filter.value.join(', ') : meaning(filter.value));
    return `${label} is empty or ${filter.op === 'empty or >' ? 'after' : 'on or after'} ${value}`;
  }
  if (filter.op === 'descendant of' || filter.op === 'descendant of or self') {
    const place = displayValue ?? String(filter.value);
    return filter.op === 'descendant of' ? `${label} is below ${place}` : `${label} is ${place} or below`;
  }
  const operator = field ? operatorsFor(field.kind).find(option => option.op === filter.op)?.label ?? filter.op : filter.op;
  const value = displayValue ?? (Array.isArray(filter.value) ? filter.value.join(', ') : meaning(filter.value));
  if (field?.kind === 'check') {
    return `${label}: ${value === '1' ? 'yes' : 'no'}`;
  }
  return `${label} ${operator} ${value}`;
};
