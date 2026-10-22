import { formatDate } from '@angular/common';
import { Injectable, inject } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';

import { RequestContextService } from '../../core/auth/request-context.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { BAOBAB_SCRIPT_WINDOW_KEY, DEFAULT_SCRIPT_DATE_LOCALE } from '../../utils/constants/script-bridge.const';
import { APP_ROUTE, DESK_ROUTE, DEV_MODE_QUERY_PARAM, DEV_MODE_VALUE } from '../../utils/constants/routes.const';

interface ScriptBridgeContext {
  doctype: string;
  name: string | null;
  metadata: Record<string, unknown>;
}

interface ScriptBridgeWindow extends Window {
  [BAOBAB_SCRIPT_WINDOW_KEY]?: Record<string, unknown>;
}

@Injectable({ providedIn: 'root' })
export class BaobabScriptBridgeService {
  private readonly http = inject(BaobabHttpService);
  private readonly overlay = inject(OverlayManagerService);
  private readonly router = inject(Router);
  private readonly context = inject(RequestContextService);

  private activeContext: ScriptBridgeContext | null = null;

  mount(doctype: string, name: string | null, metadata: Record<string, unknown>): void {
    this.activeContext = { doctype, name, metadata };
    this.windowRef()[BAOBAB_SCRIPT_WINDOW_KEY] = {
      get_context: () => this.context.context(),
      get_doc: (type: string, key: string) => firstValueFrom(this.http.getDocument(type, key)),
      get_list: (type: string, limit = 20, offset = 0) =>
        firstValueFrom(this.http.getListPage(type, limit, offset)),
      get_form_runtime: (type: string) => firstValueFrom(this.http.getFormRuntime(type)),
      get_meta: (type: string) => firstValueFrom(this.http.getSchema(type)),
      get_current_doc: () => this.activeContext,
      msgprint: (message: string, title = 'Baobab') => this.overlay.showInfo(title, message),
      notify: (message: string, title = 'Baobab') => this.overlay.showSuccess(title, message),
      confirm: (message: string) => firstValueFrom(this.overlay.confirm(message)),
      set_route: (doctypeValue: string, documentName: string | null = null) =>
        this.navigateToDocument(doctypeValue, documentName),
      new_doc: (doctypeValue: string, builder = false) => this.navigateToNewDocument(doctypeValue, builder),
      today: () => formatDate(new Date(), 'yyyy-MM-dd', DEFAULT_SCRIPT_DATE_LOCALE),
      now: () => new Date().toISOString(),
      format_date: (value: string | Date, pattern = 'mediumDate') =>
        formatDate(value, pattern, DEFAULT_SCRIPT_DATE_LOCALE)
    };
  }

  unmount(): void {
    this.activeContext = null;
    delete this.windowRef()[BAOBAB_SCRIPT_WINDOW_KEY];
  }

  private navigateToDocument(doctype: string, name: string | null): Promise<boolean> {
    const commands = name
      ? ['/', DESK_ROUTE, APP_ROUTE, doctype, name]
      : ['/', DESK_ROUTE, APP_ROUTE, doctype];
    return this.router.navigate(commands);
  }

  private navigateToNewDocument(doctype: string, builder: boolean): Promise<boolean> {
    return this.router.navigate(['/', DESK_ROUTE, APP_ROUTE, doctype, 'new'], {
      queryParams: builder ? { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE } : undefined
    });
  }

  private windowRef(): ScriptBridgeWindow {
    return window as ScriptBridgeWindow;
  }
}
