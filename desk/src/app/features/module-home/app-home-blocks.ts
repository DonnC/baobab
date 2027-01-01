import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import type { DocumentField, TableColumnDef, VfLinkDataSource, VfPageBlockType } from 'vant-flow';

import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { fieldKind, listFilterFields } from '../../utils/helpers/list-filter.helper';
import { BaobabLinkDataSourceService } from '../document-view/baobab-link-data-source.service';
import { AppHomeService } from './app-home.service';
import { AppsBlockComponent } from './apps-block.component';
import { MostUsedBlockComponent } from './most-used-block.component';

const DOCUMENTS = 'desk://documents';
const FIELDS = 'desk://fields';
const NUMBERS = 'desk://number-fields';
const PAGES = 'desk://pages';

const field = (fieldname: string, fieldtype: DocumentField['fieldtype'], label: string, extra: Partial<DocumentField> = {}): DocumentField =>
  ({ id: fieldname, fieldname, fieldtype, label, ...extra });
const choice = (data_source: string) => ({ data_source, mapping: { id: 'id', title: 'title', description: 'description' }, cache: false });
const pick = (fieldname: string, label: string, source: string, extra: Partial<DocumentField> = {}): DocumentField =>
  field(fieldname, 'Link', label, { link_config: choice(source), placeholder: 'Search', ...extra });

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
/** A shortcut that opens a list, rather than a new record, a page or an address. */
const LISTS = 'doc.document && !doc.open';

/** Blocks of a home: Number, List and Shortcut read a document's records, Apps shows what the person can open, and Most used what they open most. */
export const HOME_BLOCKS: VfPageBlockType[] = [
  { type: 'Apps', label: 'Apps', component: AppsBlockComponent, width: 'full' },
  { type: 'MostUsed', label: 'Most used', component: MostUsedBlockComponent, width: 'full', settings: [
    field('limit', 'Select', 'How many', { options: '4\n8\n12', placeholder: '8' })] },
  { type: 'Number', settings: [
    DOCUMENT, FILTERS, pick('sum', 'Add up', NUMBERS, { ...withDocument, placeholder: 'Count the records' }),
    TONE, OPENS, REFRESH] },
  { type: 'Shortcut', settings: [
    field('open', 'Select', 'Opens', { options: 'new | A new record\npage | A page or portal\naddress | A web address', placeholder: 'A list of records' }),
    { ...DOCUMENT, description: '', depends_on: "!doc.open || doc.open === 'new'" },
    pick('page', 'Page', PAGES, { depends_on: "doc.open === 'page'" }),
    { ...FILTERS, depends_on: LISTS }, field('count', 'Data', 'Count', { depends_on: LISTS, placeholder: '{} open', description: 'Leave empty to show none.' }),
    { ...TONE, depends_on: `${LISTS} && doc.count` }, { ...OPENS, label: 'Address', depends_on: "doc.open === 'address'", placeholder: 'https://' }] },
  { type: 'List', settings: [
    DOCUMENT, FILTERS, pick('show', 'Second line', FIELDS, withDocument), pick('badge', 'Badge', FIELDS, withDocument),
    pick('order_by', 'Sort by', FIELDS, { ...withDocument, placeholder: 'Newest first' }),
    field('order', 'Select', 'Order', { depends_on: 'doc.order_by', options: 'asc | Lowest first\ndesc | Highest first' }),
    field('limit', 'Select', 'Rows', { ...withDocument, options: '3\n5\n10\n20', placeholder: '5' }),
    field('empty', 'Data', 'Text when empty', { placeholder: 'Nothing here.' }), OPENS, REFRESH] }
];

/** The second line under a field in a picker: its stored name, and who sets it when people do not. */
export const fieldNote = (fieldname: string): string =>
  fieldname === 'workflow_state' ? 'workflow_state · set by the approval workflow' : fieldname;

/** Offers the documents a person may read, the fields of the one they chose, and the pages they may open. Other links search records as on a form. */
@Injectable({ providedIn: 'root' })
export class AppHomeChoices {
  private readonly cache = inject(SchemaCacheService);
  private readonly homes = inject(AppHomeService);
  private readonly records = inject(BaobabLinkDataSourceService);

  readonly dataSource: VfLinkDataSource = async request => {
    const source = request.config?.data_source;
    if (![DOCUMENTS, FIELDS, NUMBERS, PAGES].includes(source)) return this.records.dataSource(request);
    const found = source === DOCUMENTS ? await this.documents() : source === PAGES ? await this.pages() : await this.fields(String(request.frm.get_value('document') ?? ''), source === NUMBERS);
    const query = (request.query ?? '').trim().toLowerCase();
    return found.filter(item => `${item.id} ${item.title}`.toLowerCase().includes(query));
  };

  private async documents(): Promise<Array<{ id: string; title: string }>> {
    const [status, documents] = await Promise.all([firstValueFrom(this.cache.getSystemStatus()), firstValueFrom(this.cache.getDocumentSummaries())]);
    return documents.filter(document => status.security?.documents?.[document.resource_name]?.read)
      .map(document => ({ id: document.resource_name, title: document.resource_label }))
      .sort((a, b) => a.title.localeCompare(b.title));
  }

  private async pages(): Promise<Array<{ id: string; title: string }>> {
    const apps = await firstValueFrom(this.cache.getApps());
    const pages = await Promise.all(apps.map(app => this.homes.pages(app.appId)));
    return pages.flatMap(({ web_pages, portals }, index) => [
      ...web_pages.map(page => ({ id: page.route_path, title: page.title })),
      ...portals.map(portal => ({ id: `${apps[index].appId}/${portal.id}`, title: `${portal.title} (portal)` }))
    ]);
  }

  private async fields(documentType: string, numbers: boolean): Promise<Array<{ id: string; title: string; description: string }>> {
    const schema = documentType ? await firstValueFrom(this.cache.getSchema(documentType, true)).catch(() => null) : null;
    if (!schema) return [];
    // The label people know, with the name a saved block stores beneath it, so the two can be matched.
    if (!numbers) return listFilterFields(schema).map(item => ({ id: item.fieldname, title: item.label, description: fieldNote(item.fieldname) }));
    return schema.fields.filter(item => fieldKind(item.fieldtype) === 'number' && item.storage === 'physical')
      .map(item => ({ id: item.fieldname, title: item.label, description: fieldNote(item.fieldname) }));
  }
}
