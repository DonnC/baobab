import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, effect, inject } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, distinctUntilChanged, from, map, of, switchMap } from 'rxjs';
import { BbEmptyState } from '@baobab/ui-angular';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabWebPageRuntime } from '../../data-access/models/baobab-api.models';
import { RequestContextService } from '../../core/auth/request-context.service';
import { BrowserAuth } from '../../core/auth/browser-auth';
import { DESK_ROUTE } from '../../utils/constants/routes.const';
import { WebPageHostComponent } from './web-page-host.component';

interface RuntimePageState {
  page: BaobabWebPageRuntime | null;
  error: string | null;
}

/** The address segment under Desk for a web page shown inside Desk: /desk/page/<route>. */
export const DESK_PAGE_SEGMENT = 'page';

/** A page's own setting: shown inside Desk, with its sidebar and top bar. */
export const showsInDesk = (page: Pick<BaobabWebPageRuntime, 'show_in'> | null | undefined): boolean => page?.show_in === 'Desk';

/**
 * Opens a web page by its address. On its own it fills the window with a small header; under /desk/page it sits
 * inside Desk. A page set to show in Desk that is opened on its own moves to its Desk address.
 */
@Component({
  selector: 'app-web-page-runtime',
  standalone: true,
  imports: [BbEmptyState, WebPageHostComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex flex-col bg-background text-foreground', '[class.min-h-screen]': '!embedded', '[class.flex-1]': 'embedded', '[class.overflow-y-auto]': 'embedded' },
  template: `
    @if (pageState(); as state) {
      @if (state.page; as page) {
        @if (embedded) {
          <div class="mx-auto w-full max-w-6xl px-4 py-6 sm:px-8">
            <h1 class="mb-4 text-xl font-semibold tracking-tight text-foreground">{{ page.title }}</h1>
            <app-web-page-host [page]="page" />
          </div>
        } @else if (!showsInDesk(page)) {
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
            <app-web-page-host class="mx-auto min-h-[70vh] w-full max-w-6xl rounded-xl border border-border bg-card shadow-xs" [page]="page" />
          </div>
        </section>
        }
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
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly http = inject(BaobabHttpService);
  private readonly requestContext = inject(RequestContextService);
  private readonly browserAuth = inject(BrowserAuth);

  /** True under /desk/page, inside Desk's sidebar and top bar. */
  protected readonly embedded = this.route.snapshot?.data?.['embedded'] === true;
  protected readonly showsInDesk = showsInDesk;

  protected readonly pageState = toSignal(
    this.route.url.pipe(
      map(segments => {
        const parts = segments.map(segment => segment.path);
        const rawPath = (this.embedded && parts[0] === DESK_PAGE_SEGMENT ? parts.slice(1) : parts).join('/');
        return rawPath ? `/${rawPath}` : '/';
      }),
      distinctUntilChanged(),
      switchMap(path => this.resolvePageState(path))
    ),
    { initialValue: { page: null, error: null } as RuntimePageState }
  );

  constructor() {
    effect(() => {
      const page = this.pageState()?.page;
      if (page && !this.embedded && showsInDesk(page) && !page.metadata?.['public']) {
        void this.router.navigateByUrl(`/${DESK_ROUTE}/${DESK_PAGE_SEGMENT}${page.route_path}`, { replaceUrl: true });
      }
    });
  }

  protected openDesk(module: string): void {
    void this.router.navigate(['/', 'desk', 'module', module]);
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

  /**
   * Anonymous visitors use the guest resolver directly rather than waiting for a private 401. A page that is not
   * public asks them to sign in, then comes back to it.
   */
  private resolveAsGuest(path: string) {
    return this.http.resolveWebPage(path, true).pipe(
      map(page => ({ page, error: null } as RuntimePageState)),
      catchError(error => {
        if (error instanceof HttpErrorResponse && (error.status === 401 || error.status === 403)) {
          const returnUrl = this.embedded ? `/${DESK_ROUTE}/${DESK_PAGE_SEGMENT}${path}` : path;
          void this.router.navigate(['/login'], { queryParams: { returnUrl }, replaceUrl: true });
          return of<RuntimePageState>({ page: null, error: null });
        }
        return of<RuntimePageState>(this.buildResolveErrorState(path, error));
      })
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

  private buildResolveErrorState(path: string, error: unknown): RuntimePageState {
    if (error instanceof HttpErrorResponse) {
      if (error.status === 404) {
        return {
          page: null,
          error: `No web page was found at ${path}.`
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

}
