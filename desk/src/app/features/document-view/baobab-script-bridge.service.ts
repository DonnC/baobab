import { formatDate } from '@angular/common';
import { BrandingService } from '../../core/branding/branding.service';
import { Injectable, inject } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { BbOverlay } from '@baobab/ui-angular';

import { RequestContextService } from '../../core/auth/request-context.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BAOBAB_SCRIPT_WINDOW_KEY, DEFAULT_SCRIPT_DATE_LOCALE } from '../../utils/constants/script-bridge.const';
import { APP_ROUTE, DESK_ROUTE, DEV_MODE_QUERY_PARAM, DEV_MODE_VALUE } from '../../utils/constants/routes.const';

interface ScriptBridgeContext {
  documentType: string;
  name: string | null;
  metadata: Record<string, unknown>;
}

interface ScriptBridgeWindow extends Window {
  [BAOBAB_SCRIPT_WINDOW_KEY]?: Record<string, unknown>;
}

/** Filters as [field, operator, value] triples, as the list API takes them, and an optional sort. */
interface ScriptListOptions {
  filters?: Array<[string, string, string | string[]]>;
  order_by?: string;
  order?: 'asc' | 'desc';
}

@Injectable({ providedIn: 'root' })
export class BaobabScriptBridgeService {
  private readonly branding = inject(BrandingService);
  private readonly http = inject(BaobabHttpService);
  private readonly overlay = inject(BbOverlay);
  private readonly router = inject(Router);
  private readonly context = inject(RequestContextService);

  private activeContext: ScriptBridgeContext | null = null;

  mount(documentType: string, name: string | null, metadata: Record<string, unknown>, reload: () => void = () => undefined): void {
    this.activeContext = { documentType, name, metadata };
    this.windowRef()[BAOBAB_SCRIPT_WINDOW_KEY] = {
      get_context: () => this.context.context(),
      get_doc: (type: string, key: string) => firstValueFrom(this.http.getDocument(type, key)),
      get_list: (type: string, limit = 20, offset = 0, options: ScriptListOptions = {}) =>
        firstValueFrom(this.http.getListResult(type, {
          limit, offset, filters: options.filters, orderBy: options.order_by, order: options.order
        })).then(result => result.rows),
      get_count: (type: string, filters: ScriptListOptions['filters'] = []) =>
        firstValueFrom(this.http.getListResult(type, { limit: 1, offset: 0, filters })).then(result => result.total ?? 0),
      get_form_runtime: (type: string) => firstValueFrom(this.http.getFormRuntime(type)),
      get_meta: (type: string) => firstValueFrom(this.http.getSchema(type)),
      get_current_doc: () => this.activeContext,
      call_method: (type: string, key: string, method: string, args: Record<string, unknown> = {}) =>
        firstValueFrom(this.http.callMethod(type, key, method, args)),
      msgprint: (message: string, title = this.branding.productName()) => this.overlay.showInfo(title, message),
      notify: (message: string, title = this.branding.productName()) => this.overlay.showSuccess(title, message),
      confirm: (message: string) => firstValueFrom(this.overlay.confirm(message)),
      set_route: (documentTypeValue: string, documentName: string | null = null) =>
        this.navigateToDocument(documentTypeValue, documentName),
      new_doc: (documentTypeValue: string, builder = false) => this.navigateToNewDocument(documentTypeValue, builder),
      // Opens another Desk page by its address; only Desk's own pages.
      go_to: (path: string) => path.startsWith(`/${DESK_ROUTE}/`) && !path.includes('..') ? this.router.navigateByUrl(path) : Promise.resolve(false),
      // Loads the record again as saved, for a script whose button changed it on the server.
      reload: () => reload(),
      today: () => formatDate(new Date(), 'yyyy-MM-dd', DEFAULT_SCRIPT_DATE_LOCALE),
      now: () => new Date().toISOString(),
      format_date: (value: string | Date, pattern = 'mediumDate') =>
        formatDate(value, pattern, DEFAULT_SCRIPT_DATE_LOCALE)
    };
  }

  /** Keeps the mounted form's metadata current (lists the builder loads later) without mounting again. */
  updateMetadata(metadata: Record<string, unknown>): void {
    if (this.activeContext) this.activeContext = { ...this.activeContext, metadata };
  }

  unmount(): void {
    this.activeContext = null;
    delete this.windowRef()[BAOBAB_SCRIPT_WINDOW_KEY];
  }

  private navigateToDocument(documentType: string, name: string | null): Promise<boolean> {
    const commands = name
      ? ['/', DESK_ROUTE, APP_ROUTE, documentType, name]
      : ['/', DESK_ROUTE, APP_ROUTE, documentType];
    return this.router.navigate(commands);
  }

  private navigateToNewDocument(documentType: string, builder: boolean): Promise<boolean> {
    return this.router.navigate(['/', DESK_ROUTE, APP_ROUTE, documentType, 'new'], {
      queryParams: builder ? { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE } : undefined
    });
  }

  private windowRef(): ScriptBridgeWindow {
    return window as ScriptBridgeWindow;
  }
}
