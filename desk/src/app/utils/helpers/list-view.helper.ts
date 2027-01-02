import { BaobabDisplayAwareDocument, BaobabDocument, BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';
import { formatDuration } from 'vant-flow';
import { formatDay, formatMoment, formatNumber, regionalFormat } from './regional-format';

export interface ListViewColumn {
  key: string;
  label: string;
  fieldtype?: string;
}

export type ListCellValue = string | number;

export interface ListCellDisplay {
  text: string;
  icon: 'paperclip' | 'file-image' | 'layers' | null;
  tone: 'default' | 'muted' | 'success';
}

const NUMBER_FIELD_TYPES = new Set(['int', 'float', 'currency', 'percent']);
const NON_EXPORTABLE_FIELD_TYPES = new Set(['attach', 'attachment', 'signature', 'table', 'childtable', 'jsontable']);

const DEFAULT_COLUMNS: ListViewColumn[] = [
  { key: 'name', label: 'Name' }
];

export const buildListColumns = (schema: BaobabResourceDefinition): ListViewColumn[] => {
  const dynamicColumns = schema.fields
    .filter(field => field.in_list_view)
    .map(field => ({
      key: field.fieldname,
      label: field.label,
      fieldtype: field.fieldtype
    }));

  // A random id (UUID) means nothing to a person: when other columns name the record, the id column is left out.
  // Otherwise it is labelled ID if a field already shows as "Name".
  const randomId = (schema.autoname ?? '').toUpperCase() === 'UUID' && dynamicColumns.length > 0;
  const nameTaken = dynamicColumns.some(column => column.label?.trim().toLowerCase() === 'name');
  const idColumns = randomId ? [] : DEFAULT_COLUMNS.map(column => nameTaken ? { ...column, label: 'ID' } : column);
  const seen = new Set<string>();
  return [...idColumns, ...dynamicColumns].filter(column => {
    if (seen.has(column.key)) {
      return false;
    }

    seen.add(column.key);
    return true;
  });
};

export const readCellValue = (row: BaobabDocument, key: string): string => {
  return buildCellDisplay(row, key).text;
};

export const buildCellDisplay = (
  row: BaobabDocument,
  key: string,
  fieldtype?: string | null
): ListCellDisplay => {
  const displayOverrides = (row as BaobabDisplayAwareDocument).__display ?? {};
  const displayValue = displayOverrides[key];
  if (typeof displayValue === 'string' && displayValue.trim().length > 0) {
    return {
      text: displayValue,
      icon: null,
      tone: 'default'
    };
  }

  const value = row[key];
  if (value === null || value === undefined || value === '') {
    return {
      text: '--',
      icon: null,
      tone: 'muted'
    };
  }

  const normalizedFieldType = fieldtype?.trim().toLowerCase() ?? null;
  if (normalizedFieldType === 'attach' || normalizedFieldType === 'attachment') {
    return {
      text: hasMeaningfulValue(value) ? 'Attached' : '--',
      icon: hasMeaningfulValue(value) ? 'paperclip' : null,
      tone: hasMeaningfulValue(value) ? 'success' : 'muted'
    };
  }

  if (normalizedFieldType === 'signature') {
    return {
      text: hasMeaningfulValue(value) ? 'Signed' : '--',
      icon: hasMeaningfulValue(value) ? 'file-image' : null,
      tone: hasMeaningfulValue(value) ? 'success' : 'muted'
    };
  }

  if (normalizedFieldType === 'table' || normalizedFieldType === 'childtable' || normalizedFieldType === 'jsontable') {
    return {
      text: describeCollectionValue(value),
      icon: 'layers',
      tone: hasMeaningfulValue(value) ? 'default' : 'muted'
    };
  }

  if (isDateLikeField(key) && isDateLikeValue(value)) {
    // A date field, or a value with no time of day, has no time worth showing.
    const dateOnly = normalizedFieldType === 'date' || (typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value));
    return {
      text: dateOnly ? formatDay(value as string) : formatMoment(value as string),
      icon: null,
      tone: 'default'
    };
  }

  if (normalizedFieldType === 'duration' && Number.isFinite(Number(value))) {
    // Stored as seconds; shown as people type it, 1h 30m.
    return { text: formatDuration(value), icon: null, tone: 'default' };
  }

  if (NUMBER_FIELD_TYPES.has(normalizedFieldType ?? '') && (typeof value === 'number' || (typeof value === 'string' && value.trim() !== '' && Number.isFinite(Number(value))))) {
    // Amounts keep the workspace's currency places; other numbers keep the decimals they have.
    const text = formatNumber(value, normalizedFieldType === 'currency' ? regionalFormat().currencyPrecision : undefined);
    return {
      text: normalizedFieldType === 'percent' ? `${text}%` : text,
      icon: null,
      tone: 'default'
    };
  }

  return {
    text: String(value),
    icon: null,
    tone: 'default'
  };
};

export const compareCellValue = (row: BaobabDocument, key: string): ListCellValue => {
  const value = row[key];
  if (value === null || value === undefined || value === '') {
    return '';
  }

  if (typeof value === 'number') {
    return value;
  }

  if (isDateLikeField(key) && isDateLikeValue(value)) {
    return new Date(value).getTime();
  }

  return String(value).toLowerCase();
};

export const isExportableListField = (fieldtype?: string | null): boolean =>
  !fieldtype || !NON_EXPORTABLE_FIELD_TYPES.has(fieldtype.trim().toLowerCase());

const isDateLikeField = (key: string): boolean => /(?:_at|date|time)$/i.test(key);

const isDateLikeValue = (value: unknown): value is string | number | Date => {
  if (value instanceof Date || typeof value === 'number') {
    return true;
  }

  return typeof value === 'string' && !Number.isNaN(Date.parse(value));
};

const hasMeaningfulValue = (value: unknown): boolean => {
  if (value === null || value === undefined || value === '') {
    return false;
  }
  if (Array.isArray(value)) {
    return value.length > 0;
  }
  if (typeof value === 'object') {
    return Object.keys(value as Record<string, unknown>).length > 0;
  }
  return true;
};

const describeCollectionValue = (value: unknown): string => {
  if (!hasMeaningfulValue(value)) {
    return '--';
  }

  if (Array.isArray(value)) {
    return `${value.length} row${value.length === 1 ? '' : 's'}`;
  }

  if (typeof value === 'object') {
    return 'Set';
  }

  return 'Set';
};
