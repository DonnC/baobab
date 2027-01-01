import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import type { VfPageBlock, VfPageData, VfPageDataSource, VfPageDefinition } from 'vant-flow';

import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabAppPages } from '../../data-access/models/baobab-api.models';
import { API_BASE_URL } from '../../utils/constants/api-endpoints.const';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { ListFilter, encodeFilters } from '../../utils/helpers/list-filter.helper';

/** Whose copy of a home it is: the app's own, everyone's in the workspace, or the person's. */
export type AppHomeLevel = 'APP' | 'SITE' | 'USER';

/** The address of the web page a home shows in place of its blocks, or '' when it shows blocks. */
export function homeWebPage(page: VfPageDefinition | null | undefined): string {
  const value = (page as { web_page?: unknown } | null | undefined)?.web_page;
  return typeof value === 'string' ? value.trim() : '';
}

/** The home with this web page in place of its blocks, or showing its blocks when the address is empty. */
export function withWebPage(page: VfPageDefinition, address: string): VfPageDefinition {
  const { web_page: _dropped, ...rest } = page as VfPageDefinition & { web_page?: string };
  return (address.trim() ? { ...rest, web_page: address.trim() } : rest) as VfPageDefinition;
}

export interface AppHome {
  app_id: string;
  level: AppHomeLevel | null;
  page: VfPageDefinition | null;
  /** The home this copy was made from has changed since. */
  outdated: boolean;
  can_design: boolean;
  can_ship: boolean;
}

/** The id of Desk's own first page, beside the apps' homes. */
export const DESK_HOME = 'desk';

type ServerAnswers = Record<string, { value?: unknown; error?: string; denied?: boolean }>;

@Injectable({ providedIn: 'root' })
export class AppHomeService {
  private readonly http = inject(HttpClient);
  private readonly server = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);

  home(appId: string): Promise<AppHome> {
    return firstValueFrom(this.http.get<AppHome>(this.url(appId)));
  }

  save(appId: string, page: VfPageDefinition, level: AppHomeLevel): Promise<AppHome> {
    return firstValueFrom(this.http.put<AppHome>(this.url(appId), page, { params: { level } }));
  }

  reset(appId: string, level: AppHomeLevel): Promise<AppHome> {
    return firstValueFrom(this.http.delete<AppHome>(this.url(appId), { params: { level } }));
  }

  /** Puts a block on the person's own copy of an app's home. */
  async add(appId: string, block: Omit<VfPageBlock, 'id' | 'fieldname'>): Promise<AppHome> {
    const { page } = await this.home(appId);
    const blocks = page?.blocks ?? [];
    const taken = new Set(blocks.map(item => item.fieldname));
    let fieldname = 'added';
    for (let count = 2; taken.has(fieldname); count++) fieldname = `added_${count}`;
    return this.save(appId, { ...(page ?? emptyHome(appId)), blocks: [...blocks, { ...block, id: fieldname, fieldname }] }, 'USER');
  }

  /** The server counts and lists; Desk adds where each number and record opens. */
  readonly dataSource: VfPageDataSource = async ({ blocks, frm }) => {
    // A block about a document the person may not read is left out, not shown with "You do not have access".
    const readable = new Set(await firstValueFrom(this.cache.getSystemStatus()).then(status => status.loaded_document_types ?? []).catch(() => null) ?? []);
    const hide = (block: VfPageBlock) => frm?.set_df_property(block.fieldname, 'hidden', true);
    const unreadable = blocks.filter(block => block.settings?.['document'] && readable.size > 0 && !readable.has(String(block.settings['document'])));
    unreadable.forEach(hide);
    blocks = blocks.filter(block => !unreadable.includes(block));
    const answered: Record<string, VfPageData> = Object.fromEntries(await Promise.all(blocks.filter(opensOnly)
      .map(async block => [block.fieldname, await this.shortcut(block)] as const)));
    const asked = blocks.filter(block => block.settings?.['document'] && !opensOnly(block) && !['page', 'address'].includes(block.settings['open']));
    if (!asked.length) return answered;
    const answers = await firstValueFrom(this.http.post<ServerAnswers>(`${API_BASE_URL}/api/system/apps/home/data`,
      { blocks: asked.map(({ fieldname, type, settings }) => ({ fieldname, type, settings })) }));
    asked.filter(block => answers[block.fieldname]?.denied).forEach(hide);
    return { ...answered, ...Object.fromEntries(asked.filter(block => answers[block.fieldname] && !answers[block.fieldname].denied)
      .map(block => [block.fieldname, withTargets(block, answers[block.fieldname])])) };
  };

  /** The web pages and portals of an app; none when the person may not open it. */
  pages(appId: string): Promise<BaobabAppPages> {
    return firstValueFrom(this.cache.getAppPages(appId)).catch(() => ({ web_pages: [], portals: [] }));
  }

  private async shortcut(block: VfPageBlock): Promise<VfPageData> {
    if (block.settings?.['open'] !== 'page') return { value: { target: shortcutTarget(block) } };
    const page = String(block.settings['page'] ?? '');
    if (isWebPage(page)) return { value: { target: page } };
    // The server knows where a portal is served.
    const [app, id] = page.split('/');
    const portal = (await this.pages(app)).portals.find(item => item.id === id);
    return portal ? { value: { target: portal.url } } : { error: 'Not available.' };
  }

  private url(appId: string): string {
    return `${API_BASE_URL}/api/system/apps/${encodeURIComponent(appId)}/home`;
  }
}

export const emptyHome = (appId: string): VfPageDefinition => ({ name: `${appId}-home`, title: '', blocks: [], client_script: '' });

/** A web page is kept by its route, a portal as `app/portal`. */
export const isWebPage = (page: unknown): boolean => /^\/(?!\/)/.test(String(page ?? ''));

/** A shortcut without a count needs no numbers from the server. One to an address has it in its settings. */
const opensOnly = ({ type, settings }: VfPageBlock): boolean =>
  type === 'Shortcut' && (settings?.['open'] === 'page' ? !!settings['page'] : !!settings?.['document'] && (!!settings['open'] || !settings['count']));

/** An address shortcut may also name a document: it then shows only to people who may read that document. */
const shortcutTarget = (block: VfPageBlock): string =>
  block.settings?.['open'] === 'address' ? String(block.settings['target'] ?? '')
    : block.settings?.['open'] === 'new' ? `${documentTarget(block)}/new` : recordsTarget(block);

function withTargets(block: VfPageBlock, answer: { value?: unknown; error?: string }): VfPageData {
  if (answer.error !== undefined) return { error: answer.error };
  const target = block.settings?.['target'] || recordsTarget(block);
  if (block.type !== 'List') return { value: { value: answer.value, target } };
  const rows = (answer.value as Array<Record<string, string>>).map(row => ({ ...row, target: rowTarget(block, row['name']) }));
  return { value: { rows, target } };
}

/** A record of the list; a report opens to its results, as from Desk's report list. */
const rowTarget = (block: VfPageBlock, name: string): string =>
  block.settings?.['document'] === REPORT ? `/${DESK_ROUTE}/reports/${encodeURIComponent(name)}` : `${documentTarget(block)}/${encodeURIComponent(name)}`;

const REPORT = 'Report';

const documentTarget = (block: VfPageBlock): string =>
  `/${DESK_ROUTE}/${APP_ROUTE}/${encodeURIComponent(String(block.settings?.['document']))}`;

/** The list of exactly the records a block counts or shows. */
export function recordsTarget(block: VfPageBlock): string {
  const filters = encodeFilters(listFilters(block.settings?.['filters']));
  return documentTarget(block) + (filters ? `?filters=${encodeURIComponent(filters)}` : '');
}

/** Filters as the list view keeps them, from rows people filled in or from `[field, operator, value]`. */
function listFilters(filters: unknown): ListFilter[] {
  if (!Array.isArray(filters)) return [];
  return filters.map(filter => {
    const [field, op, value] = Array.isArray(filter) ? filter : [filter.field, filter.op || '=', filter.value ?? ''];
    if (op === 'in') return { field, op, value: (Array.isArray(value) ? value : String(value).split(',')).map(item => String(item).trim()) };
    return { field, op, value: op === 'like' ? String(value).replace(/^%|%$/g, '') : String(value) };
  }) as ListFilter[];
}
