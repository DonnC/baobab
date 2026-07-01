import { formatDate } from '@angular/common';

import { BaobabDocument, BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';
import { SYSTEM_DATE_TIME_FORMAT } from '../constants/ui-shell.const';

export interface ListViewColumn {
  key: string;
  label: string;
}

export type ListCellValue = string | number;

const DEFAULT_COLUMNS: ListViewColumn[] = [
  { key: 'name', label: 'Name' },
  { key: 'docstatus', label: 'Status' },
  { key: 'modified_at', label: 'Updated' }
];

export const buildListColumns = (schema: BaobabResourceDefinition): ListViewColumn[] => {
  const dynamicColumns = schema.fields
    .filter(field => field.in_list_view)
    .map(field => ({
      key: field.fieldname,
      label: field.label
    }));

  const seen = new Set<string>();
  return [...DEFAULT_COLUMNS, ...dynamicColumns].filter(column => {
    if (seen.has(column.key)) {
      return false;
    }

    seen.add(column.key);
    return true;
  });
};

export const readCellValue = (row: BaobabDocument, key: string): string => {
  const value = row[key];
  if (value === null || value === undefined || value === '') {
    return '--';
  }

  if (isDateLikeField(key) && isDateLikeValue(value)) {
    return formatDate(value, SYSTEM_DATE_TIME_FORMAT, 'en-GB');
  }

  return String(value);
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

const isDateLikeField = (key: string): boolean => /(?:_at|date|time)$/i.test(key);

const isDateLikeValue = (value: unknown): value is string | number | Date => {
  if (value instanceof Date || typeof value === 'number') {
    return true;
  }

  return typeof value === 'string' && !Number.isNaN(Date.parse(value));
};
