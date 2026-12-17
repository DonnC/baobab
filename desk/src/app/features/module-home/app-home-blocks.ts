import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import type { DocumentField, TableColumnDef, VfLinkDataSource, VfPageBlockType } from 'vant-flow';

import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { fieldKind, listFilterFields } from '../../utils/helpers/list-filter.helper';
import { BaobabLinkDataSourceService } from '../document-view/baobab-link-data-source.service';
import { AppsBlockComponent } from './apps-block.component';

const DOCUMENTS = 'desk://documents';
const FIELDS = 'desk://fields';
const NUMBERS = 'desk://number-fields';

const field = (fieldname: string, fieldtype: DocumentField['fieldtype'], label: string, extra: Partial<DocumentField> = {}): DocumentField =>
  ({ id: fieldname, fieldname, fieldtype, label, ...extra });
const choice = (data_source: string) => ({ data_source, mapping: { id: 'id', title: 'title' }, cache: false });
const pick = (fieldname: string, label: string, source: string, extra: Partial<DocumentField> = {}): DocumentField =>
  field(fieldname, 'Link', label, { link_config: choice(source), ...extra });

const FILTER_COLUMNS: TableColumnDef[] = [
  { id: 'field', fieldname: 'field', label: 'Field', fieldtype: 'Link', mandatory: true, in_list_view: true, link_config: choice(FIELDS) },
  { id: 'op', fieldname: 'op', label: 'Is', fieldtype: 'Select', default: '=', in_list_view: true,
    options: '= | equal to\n!= | not\n> | more than\n>= | at least\n< | less than\n<= | at most\nlike | containing\nin | any of\nis | set / not set' },
  { id: 'value', fieldname: 'value', label: 'Value', fieldtype: 'Data', in_list_view: true }
];
const DOCUMENT = pick('document', 'Document', DOCUMENTS, { description: 'Leave empty to fill it from a script.' });
const FILTERS = field('filters', 'Table', 'Only records where', {
  table_fields: FILTER_COLUMNS, depends_on: 'doc.document', description: '@me is the person looking; @today-7 is a week ago.'
});
const withDocument = { depends_on: 'doc.document' };
const REFRESH = field('refresh_every', 'Select', 'Refresh on a timer', {
  depends_on: '!doc.document', options: '30 | Every 30 seconds\n60 | Every minute\n300 | Every 5 minutes\n900 | Every 15 minutes'
});
const OPENS = field('target', 'Data', 'Opens', { placeholder: 'The records' });

const TONE = field('tone', 'Select', 'Colour', { options: 'success | Green\nwarning | Orange\ndanger | Red' });
/** A shortcut that opens a list, rather than a new record or an address. */
const LISTS = "doc.document && doc.open !== 'new'";

/** Blocks of a home: Number, List and Shortcut read a document's records, and Apps shows what the person can open. */
export const HOME_BLOCKS: VfPageBlockType[] = [
  { type: 'Apps', label: 'Apps', component: AppsBlockComponent, width: 'full' },
  { type: 'Number', settings: [
    DOCUMENT, FILTERS, pick('sum', 'Add up', NUMBERS, { ...withDocument, placeholder: 'Count the records' }),
    TONE, OPENS, REFRESH] },
  { type: 'Shortcut', settings: [
    { ...DOCUMENT, description: 'Leave empty to open a page or web address.' },
    field('open', 'Select', 'Opens', { ...withDocument, options: 'new | A new record', placeholder: 'The records' }),
    { ...FILTERS, depends_on: LISTS }, field('count', 'Data', 'Count', { depends_on: LISTS, placeholder: '{} open', description: 'Leave empty to show none.' }),
    { ...TONE, depends_on: `${LISTS} && doc.count` }, { ...OPENS, label: 'Address', depends_on: '!doc.document', placeholder: '/desk/...' }] },
  { type: 'List', settings: [
    DOCUMENT, FILTERS, pick('show', 'Second line', FIELDS, withDocument), pick('badge', 'Badge', FIELDS, withDocument),
    pick('order_by', 'Sort by', FIELDS, { ...withDocument, placeholder: 'Newest first' }),
    field('order', 'Select', 'Order', { depends_on: 'doc.order_by', options: 'asc | Lowest first\ndesc | Highest first' }),
    field('limit', 'Select', 'Rows', { ...withDocument, options: '3\n5\n10\n20', placeholder: '5' }),
    field('empty', 'Data', 'Text when empty', { placeholder: 'Nothing here.' }), OPENS, REFRESH] }
];

/** Offers the documents a person may read, and the fields of the one they chose. Other links search records as on a form. */
@Injectable({ providedIn: 'root' })
export class AppHomeChoices {
  private readonly cache = inject(SchemaCacheService);
  private readonly records = inject(BaobabLinkDataSourceService);

  readonly dataSource: VfLinkDataSource = async request => {
    const source = request.config?.data_source;
    if (![DOCUMENTS, FIELDS, NUMBERS].includes(source)) return this.records.dataSource(request);
    const found = source === DOCUMENTS ? await this.documents() : await this.fields(String(request.frm.get_value('document') ?? ''), source === NUMBERS);
    const query = (request.query ?? '').trim().toLowerCase();
    return found.filter(item => `${item.id} ${item.title}`.toLowerCase().includes(query));
  };

  private async documents(): Promise<Array<{ id: string; title: string }>> {
    const status = await firstValueFrom(this.cache.getSystemStatus());
    const readable = status.loaded_document_types.filter(type => status.security?.documents?.[type]?.read);
    const schemas = await Promise.all(readable.map(type => firstValueFrom(this.cache.getSchema(type, true)).catch(() => null)));
    return schemas.filter(schema => schema !== null)
      .map(schema => ({ id: schema.resource_name, title: schema.resource_label }))
      .sort((a, b) => a.title.localeCompare(b.title));
  }

  private async fields(documentType: string, numbers: boolean): Promise<Array<{ id: string; title: string }>> {
    const schema = documentType ? await firstValueFrom(this.cache.getSchema(documentType, true)).catch(() => null) : null;
    if (!schema) return [];
    if (!numbers) return listFilterFields(schema).map(item => ({ id: item.fieldname, title: item.label }));
    return schema.fields.filter(item => fieldKind(item.fieldtype) === 'number' && item.storage === 'physical')
      .map(item => ({ id: item.fieldname, title: item.label }));
  }
}
