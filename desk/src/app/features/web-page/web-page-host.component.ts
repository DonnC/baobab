import { ChangeDetectionStrategy, Component, ElementRef, afterRenderEffect, inject, input, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { formatDate } from '@angular/common';
import { BbOverlay } from '@baobab/ui-angular';

import { BrandingService } from '../../core/branding/branding.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { composeRuntimeMetadata } from '../../utils/helpers/runtime-metadata.helper';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabWebPageRuntime } from '../../data-access/models/baobab-api.models';
import { RequestContextService } from '../../core/auth/request-context.service';

interface ListOptions {
  limit?: number;
  offset?: number;
  filters?: Record<string, string | number>;
  /** Only these fields, newest or oldest first by order_by: what the page shows, not whole records. */
  fields?: string[];
  where?: Array<[string, string, string | string[]]>;
  order_by?: string;
  order?: 'asc' | 'desc';
}

const triples = (filters: Record<string, string | number> = {}): Array<[string, string, string]> =>
  Object.entries(filters).map(([field, value]) => [field, '=', String(value)]);

const isListOptions = (value: ListOptions | Record<string, string | number>): value is ListOptions =>
  'limit' in value || 'offset' in value || 'filters' in value || 'fields' in value || 'where' in value || 'order_by' in value;

/**
 * Shows one web page: its HTML and styles, then runs its script with the \`baobab\` helper as the signed-in person.
 * Used for a page on its own, a page inside Desk and an app home that is a web page.
 */
@Component({
  selector: 'app-web-page-host',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'block' },
  template: `<div #pageHost class="min-h-[50vh]"></div>`
})
export class WebPageHostComponent {
  readonly page = input.required<BaobabWebPageRuntime>();
  /** Sets the browser tab's title to the page's while it shows. */
  readonly ownTitle = input(true);

  private readonly branding = inject(BrandingService);
  private readonly router = inject(Router);
  private readonly http = inject(BaobabHttpService);
  private readonly schemaCache = inject(SchemaCacheService);
  private readonly overlay = inject(BbOverlay);
  private readonly requestContext = inject(RequestContextService);

  private readonly hostRef = viewChild.required<ElementRef<HTMLDivElement>>('pageHost');
  private styleElement: HTMLStyleElement | null = null;
  private readonly originalTitle = document.title;
  private pageAbort: AbortController | null = null;
  private cleanups: Array<() => void> = [];

  constructor() {
    afterRenderEffect(onCleanup => {
      const page = this.page();
      this.renderPage(this.hostRef().nativeElement, page);
      onCleanup(() => {
        this.disposePage();
        if (this.ownTitle()) document.title = this.originalTitle;
      });
    });
  }

  private renderPage(host: HTMLDivElement, page: BaobabWebPageRuntime): void {
    this.detachStyles();
    this.pageAbort = new AbortController();
    host.innerHTML = page.template?.trim() || this.defaultTemplate(page);
    if (page.styles?.trim()) {
      const style = document.createElement('style');
      style.textContent = page.styles;
      host.prepend(style);
      this.styleElement = style;
    }

    if (this.ownTitle()) document.title = page.title || this.branding.productName();
    void this.executePageScript(host, page);
  }

  private async executePageScript(host: HTMLDivElement, page: BaobabWebPageRuntime): Promise<void> {
    const source = page.script?.trim();
    const signal = this.pageAbort?.signal;
    if (!source) {
      return;
    }

    const pageApi = {
      root: host,
      data: page,
      signal,
      onCleanup: (cleanup: () => void) => {
        if (typeof cleanup !== 'function') throw new Error('onCleanup requires a function.');
        if (signal?.aborted) cleanup();
        else this.cleanups.push(cleanup);
      },
      query: <T extends Element = Element>(selector: string) => host.querySelector<T>(selector),
      queryAll: <T extends Element = Element>(selector: string) => Array.from(host.querySelectorAll<T>(selector)),
      html: (value: string) => {
        host.innerHTML = value;
      }
    };

    const runtimeApi = {
      context: () => ({ tenantId: this.requestContext.tenantId(), actor: this.requestContext.actor() }),
      get_doc: (documentType: string, name: string) => firstValueFrom(this.http.getDocument(documentType, name)),
      list: (
        documentType: string,
        limitOrOptions: number | ListOptions | Record<string, string | number> = 20,
        offset = 0,
        filters: Record<string, string | number> = {}
      ) => {
        if (typeof limitOrOptions === 'number') {
          return firstValueFrom(this.http.getListPage(documentType, limitOrOptions, offset, filters));
        }

        const options: ListOptions = isListOptions(limitOrOptions)
          ? limitOrOptions
          : { filters: limitOrOptions };
        if (options.fields || options.where || options.order_by) {
          return firstValueFrom(this.http.getListResult(documentType, {
            limit: Math.min(options.limit ?? 20, 500), offset: options.offset ?? 0, count: false, fields: options.fields,
            filters: [...triples(options.filters), ...(options.where ?? [])], orderBy: options.order_by ?? null, order: options.order
          })).then(result => result.rows);
        }
        return firstValueFrom(
          this.http.getListPage(
            documentType,
            options.limit ?? 20,
            options.offset ?? 0,
            options.filters ?? {}
          )
        );
      },
      /** How many records match, without fetching them. */
      count: (documentType: string, filters: Record<string, string | number> = {}, where: Array<[string, string, string | string[]]> = []) =>
        firstValueFrom(this.http.getListResult(documentType, {
          limit: 1, offset: 0, fields: ['name'], filters: [...triples(filters), ...where]
        })).then(result => result.total ?? result.rows.length),
      create_doc: (documentType: string, payload: Record<string, unknown>) =>
        firstValueFrom(this.http.createDocument(documentType, payload)),
      update_doc: (documentType: string, name: string, payload: Record<string, unknown>) =>
        firstValueFrom(this.http.updateDocument(documentType, name, payload)),
      delete_doc: (documentType: string, name: string) =>
        firstValueFrom(this.http.deleteDocument(documentType, name)),
      call_method: (documentType: string, name: string, method: string, args: Record<string, unknown> = {}) =>
        firstValueFrom(this.http.callMethod(documentType, name, method, args)),
      get: (path: string, params: Record<string, string | number> = {}) => firstValueFrom(this.http.getApi(path, params)),
      navigate: (path: string) => this.router.navigateByUrl(path),
      msgprint: (message: string, title = this.branding.productName()) => this.overlay.showInfo(title, message),
      notify: (message: string, title = this.branding.productName()) => this.overlay.showSuccess(title, message),
      today: () => formatDate(new Date(), 'yyyy-MM-dd', 'en-US'),
      now: () => new Date().toISOString()
    };

    try {
      const runner = new Function(
        'baobab',
        'host',
        'page',
        'metadata',
        `"use strict"; return (async () => {\n${source}\n})();\n//# sourceURL=${scriptUrl(page)}`
      );
      const metadata = page.metadata?.['public'] ? page.metadata
        : composeRuntimeMetadata(page.metadata ?? {}, await firstValueFrom(this.schemaCache.getSystemStatus()).catch(() => null));
      await runner(runtimeApi, host, pageApi, metadata);
    } catch (error) {
      if (signal?.aborted) return;
      const message = error instanceof Error ? error.message : 'Web page script execution failed.';
      this.overlay.showError('Web Page Error', message);
    }
  }

  private defaultTemplate(page: BaobabWebPageRuntime): string {
    return `
      <section class="p-8">
        <div class="rounded-xl border border-border bg-background p-6">
          <h2 class="mt-2 text-2xl font-semibold text-foreground">${this.escapeText(page.title)}</h2>
          <p class="mt-2 text-sm text-muted-foreground">Route ${this.escapeText(page.route_path)}</p>
        </div>
      </section>
    `;
  }

  private detachStyles(): void {
    this.styleElement?.remove();
    this.styleElement = null;
  }

  private escapeText(value: string): string {
    const span = document.createElement('span');
    span.textContent = value;
    return span.innerHTML;
  }

  private disposePage(): void {
    this.pageAbort?.abort();
    this.pageAbort = null;
    const callbacks = this.cleanups.splice(0);
    for (const cleanup of callbacks) {
      try { cleanup(); } catch (error) { console.error('Web Page cleanup failed', error); }
    }
    this.detachStyles();
  }
}

/** The name developer tools show for a page's script, such as baobab-pages/task/operations-overview.js. */
export function scriptUrl(page: Pick<BaobabWebPageRuntime, 'route_path' | 'name'>): string {
  const route = (page.route_path || page.name || 'page').replace(/^\/+/, '').replace(/[^A-Za-z0-9/_-]/g, '-') || 'page';
  return `baobab-pages/${route}.js`;
}
