import { BaobabDocument, BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';

export interface ListViewColumn {
  key: string;
  label: string;
}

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

  return String(value);
};
