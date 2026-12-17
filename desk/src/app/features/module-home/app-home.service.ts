import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import type { VfPageBlock, VfPageData, VfPageDataSource, VfPageDefinition } from 'vant-flow';

import { API_BASE_URL } from '../../utils/constants/api-endpoints.const';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { ListFilter, encodeFilters } from '../../utils/helpers/list-filter.helper';

/** Whose copy of a home it is: the app's own, everyone's in the workspace, or the person's. */
export type AppHomeLevel = 'APP' | 'SITE' | 'USER';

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

type ServerAnswers = Record<string, { value?: unknown; error?: string }>;

@Injectable({ providedIn: 'root' })
export class AppHomeService {
  private readonly http = inject(HttpClient);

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
  readonly dataSource: VfPageDataSource = async ({ blocks }) => {
    const answered = Object.fromEntries(blocks.filter(opensOnly).map(block => [block.fieldname, { value: { target: shortcutTarget(block) } }]));
    const asked = blocks.filter(block => block.settings?.['document'] && !opensOnly(block));
    if (!asked.length) return answered;
    const answers = await firstValueFrom(this.http.post<ServerAnswers>(`${API_BASE_URL}/api/system/apps/home/data`,
      { blocks: asked.map(({ fieldname, type, settings }) => ({ fieldname, type, settings })) }));
    return { ...answered, ...Object.fromEntries(asked.filter(block => answers[block.fieldname])
      .map(block => [block.fieldname, withTargets(block, answers[block.fieldname])])) };
  };

  private url(appId: string): string {
    return `${API_BASE_URL}/api/system/apps/${encodeURIComponent(appId)}/home`;
  }
}

export const emptyHome = (appId: string): VfPageDefinition => ({ name: `${appId}-home`, title: '', blocks: [], client_script: '' });

/** A shortcut without a count has nothing to ask the server. */
const opensOnly = ({ type, settings }: VfPageBlock): boolean =>
  type === 'Shortcut' && !!settings?.['document'] && (settings['open'] === 'new' || !settings['count']);

const shortcutTarget = (block: VfPageBlock): string =>
  block.settings?.['open'] === 'new' ? `${documentTarget(block)}/new` : recordsTarget(block);

function withTargets(block: VfPageBlock, answer: { value?: unknown; error?: string }): VfPageData {
  if (answer.error !== undefined) return { error: answer.error };
  const target = block.settings?.['target'] || recordsTarget(block);
  if (block.type !== 'List') return { value: { value: answer.value, target } };
  const rows = (answer.value as Array<Record<string, string>>).map(row => ({
    ...row, target: `${documentTarget(block)}/${encodeURIComponent(row['name'])}`
  }));
  return { value: { rows, target } };
}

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
