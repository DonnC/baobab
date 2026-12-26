import { Pipe, PipeTransform } from '@angular/core';

interface TitleContract { autoname: string | null; fields: { fieldname: string; label?: string | null; fieldtype?: string | null }[] }

const TITLE_LABELS = ['title', 'name', 'display name', 'full name', 'subject', 'label', 'description'];

/**
 * What people call a record, by the server's rule: its naming field, else the first Data or Text field labelled Title,
 * Name, Subject, Label or Description, else its name. Keeps a random id out of a form's heading.
 */
export function recordTitle(contract: TitleContract | null | undefined, record: Record<string, unknown> | null | undefined): string | null {
  if (!record) return null;
  const text = (key: string) => { const value = record[key]; return value === null || value === undefined || String(value).trim() === '' ? null : String(value); };
  const autoname = (contract?.autoname ?? '').trim();
  if (autoname.startsWith('field:')) { const named = text(autoname.slice('field:'.length).trim()); if (named) return named; }
  for (const field of contract?.fields ?? []) {
    const type = (field.fieldtype ?? '').toLowerCase();
    if ((type === 'data' || type === 'text') && TITLE_LABELS.includes((field.label ?? '').trim().toLowerCase())) {
      const value = text(field.fieldname);
      if (value) return value;
    }
  }
  return text('name');
}

@Pipe({ name: 'recordTitle' })
export class RecordTitlePipe implements PipeTransform {
  transform(record: Record<string, unknown> | null | undefined, contract: TitleContract | null | undefined): string | null {
    return recordTitle(contract, record);
  }
}
