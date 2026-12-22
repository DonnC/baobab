import { HttpErrorResponse } from '@angular/common/http';
import { BrandingService } from '../../core/branding/branding.service';
import { ChangeDetectionStrategy, Component, ElementRef, computed, afterRenderEffect, inject, viewChild } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, distinctUntilChanged, firstValueFrom, from, map, of, switchMap } from 'rxjs';
import { formatDate } from '@angular/common';
import { BbEmptyState, BbOverlay } from '@baobab/ui-angular';

import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { composeRuntimeMetadata } from '../../utils/helpers/runtime-metadata.helper';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabWebPageRuntime } from '../../data-access/models/baobab-api.models';
import { RequestContextService } from '../../core/auth/request-context.service';
import { BrowserAuth } from '../../core/auth/browser-auth';

interface RuntimePageState {
  page: BaobabWebPageRuntime | null;
  error: string | null;
}

interface ListOptions {
  limit?: number;
  offset?: number;
  filters?: Record<string, string | number>;
}

const isListOptions = (value: ListOptions | Record<string, string | number>): value is ListOptions =>
  'limit' in value || 'offset' in value || 'filters' in value;

@Component({
  selector: 'app-web-page-runtime',
  standalone: true,
  imports: [BbEmptyState],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex min-h-screen flex-col bg-background text-foreground' },
  template: `
    @if (pageState(); as state) {
      @if (state.page; as page) {
        <section class="flex min-h-screen flex-col">
          <div class="border-b border-border bg-card/80 px-6 py-4 backdrop-blur-sm">
            <div class="mx-auto flex w-full max-w-6xl items-center justify-between gap-4">
              <div>
                <p class="text-[11px] font-semibold uppercase tracking-[0.32em] text-muted-foreground">Web Page</p>
                <h1 class="mt-1 text-2xl font-semibold tracking-tight text-foreground">{{ page.title }}</h1>
              </div>
              <button
                type="button"
                (click)="openDesk(page.module)"
                class="bb-btn">
                Open Desk
              </button>
            </div>
          </div>

          <div class="flex-1 px-6 py-6">
            <div #pageHost class="mx-auto min-h-[70vh] w-full max-w-6xl rounded-xl border border-border bg-card shadow-xs"></div>
          </div>
        </section>
      } @else if (state.error) {
        <section class="flex flex-1 items-center justify-center px-6">
          <bb-empty-state
            title="Web Page Unavailable"
            [message]="state.error">
          </bb-empty-state>
        </section>
      }
    }
  `
})
export class WebPageRuntimeComponent {
  private readonly branding = inject(BrandingService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly http = inject(BaobabHttpService);
  private readonly schemaCache = inject(SchemaCacheService);
  private readonly overlay = inject(BbOverlay);
  private readonly requestContext = inject(RequestContextService);
  private readonly browserAuth = inject(BrowserAuth);

  private readonly hostRef = viewChild<ElementRef<HTMLDivElement>>('pageHost');
  private styleElement: HTMLStyleElement | null = null;
  private readonly originalTitle = document.title;
  private pageAbort: AbortController | null = null;
  private cleanups: Array<() => void> = [];

  protected readonly pagePath = toSignal(
    this.route.url.pipe(
      map(segments => {
        const rawPath = segments.map(segment => segment.path).join('/');
        return rawPath ? `/${rawPath}` : '/';
      }),
      distinctUntilChanged()
    ),
    { initialValue: '/' }
  );

  protected readonly pageState = toSignal(
    this.route.url.pipe(
      map(segments => {
        const rawPath = segments.map(segment => segment.path).join('/');
        return rawPath ? `/${rawPath}` : '/';
      }),
      distinctUntilChanged(),
      switchMap(path => this.resolvePageState(path))
    ),
    { initialValue: { page: null, error: null } as RuntimePageState }
  );

  protected readonly activePage = computed(() => this.pageState()?.page ?? null);

  constructor() {
    afterRenderEffect(onCleanup => {
      const page = this.activePage();
      const host = this.hostRef()?.nativeElement;
      if (!page || !host) {
        return;
      }
      this.renderPage(host, page);
      onCleanup(() => {
        this.disposePage();
        document.title = this.originalTitle;
      });
    });
  }

  protected openDesk(module: string): void {
    void this.router.navigate(['/', 'desk', 'module', module]);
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

    document.title = page.title || this.branding.productName();
    void this.executePageScript(host, page);
  }

  private resolvePageState(path: string) {
    // Pages live outside Desk's guarded routes, so a reload or a shared link resumes the sign-in here first.
    if (!this.requestContext.accessToken() && !this.requestContext.browserSession()) {
      return from(this.browserAuth.restore()).pipe(switchMap(signedIn => signedIn
        ? this.resolveSignedIn(path)
        : this.resolveAsGuest(path)));
    }
    return this.resolveSignedIn(path);
  }

  /** Anonymous visitors use the guest resolver directly rather than waiting for a private 401. */
  private resolveAsGuest(path: string) {
    return this.http.resolveWebPage(path, true).pipe(
      map(page => ({ page, error: null } as RuntimePageState)),
      catchError(error => of<RuntimePageState>(this.buildResolveErrorState(path, error)))
    );
  }

  private resolveSignedIn(path: string) {
    return this.http.resolveWebPage(path).pipe(
      map(page => ({ page, error: null } as RuntimePageState)),
      catchError(error => {
        if (error instanceof HttpErrorResponse && error.status === 404) {
          return this.http.resolveWebPage(path, true).pipe(
            map(page => ({ page, error: null } as RuntimePageState)),
            catchError(publicError => of<RuntimePageState>(this.buildResolveErrorState(path, publicError)))
          );
        }

        return of<RuntimePageState>(this.buildResolveErrorState(path, error));
      })
    );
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
        return firstValueFrom(
          this.http.getListPage(
            documentType,
            options.limit ?? 20,
            options.offset ?? 0,
            options.filters ?? {}
          )
        );
      },
      create_doc: (documentType: string, payload: Record<string, unknown>) =>
        firstValueFrom(this.http.createDocument(documentType, payload)),
      update_doc: (documentType: string, name: string, payload: Record<string, unknown>) =>
        firstValueFrom(this.http.updateDocument(documentType, name, payload)),
      delete_doc: (documentType: string, name: string) =>
        firstValueFrom(this.http.deleteDocument(documentType, name)),
      call_method: (documentType: string, name: string, method: string, args: Record<string, unknown> = {}) =>
        firstValueFrom(this.http.callMethod(documentType, name, method, args)),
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
        `"use strict"; return (async () => {\n${source}\n})();`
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

  private buildResolveErrorState(path: string, error: unknown): RuntimePageState {
    if (error instanceof HttpErrorResponse) {
      if (error.status === 404) {
        return {
          page: null,
          error: `No registered WebPage was found for ${path}.`
        };
      }

      if (error.status === 403) {
        return {
          page: null,
          error: `You do not have access to open ${path}.`
        };
      }

      if (error.status >= 500 || error.status === 0) {
        return {
          page: null,
          error: 'The server is unavailable or failed while resolving this page.'
        };
      }
    }

    return {
      page: null,
      error: `Unable to load ${path} right now.`
    };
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
