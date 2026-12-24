import { Location } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, input, resource, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { filter, firstValueFrom } from 'rxjs';
import { BbOverlay } from '@baobab/ui-angular';
import { VfPage, VfPageBuilder, VfPageDefinition, VfPageOpenEvent } from 'vant-flow';

import { RequestContextService } from '../../core/auth/request-context.service';
import { DOCUMENTS_CHANGED_CATEGORY, RealtimeService } from '../../core/realtime/realtime.service';
import { DESK_ROUTE } from '../../utils/constants/routes.const';
import { AppHomeChoices } from './app-home-blocks';
import { AppHome, AppHomeLevel, AppHomeService, emptyHome, homeWebPage, isWebPage, withWebPage } from './app-home.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabWebPageRuntime } from '../../data-access/models/baobab-api.models';
import { WebPageHostComponent } from '../web-page/web-page-host.component';

/** An app's home: shows the nearest copy, keeps its numbers current, and lets people arrange their own. */
@Component({
  selector: 'app-home-page',
  imports: [VfPage, VfPageBuilder, WebPageHostComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './app-home.component.html',
  // The builder's buttons stand beside Desk's, so they share a height.
  host: { style: '--vf-control-height: 32px' }
})
export class AppHomeComponent {
  /** Not `required`: the header around this page asks `ready()` before the first value arrives. */
  readonly appId = input('');

  private readonly homes = inject(AppHomeService);
  private readonly router = inject(Router);
  private readonly location = inject(Location);
  private readonly overlay = inject(BbOverlay);
  private readonly context = inject(RequestContextService);
  protected readonly choices = inject(AppHomeChoices);
  private readonly page = viewChild(VfPage);
  private readonly http = inject(BaobabHttpService);

  /** A home that cannot load leaves the documents below it in place. */
  protected readonly home = resource<AppHome | null, string | undefined>({
    params: () => this.appId() || undefined, loader: ({ params }) => this.homes.home(params).catch(() => null)
  });
  protected readonly draft = signal<VfPageDefinition | null>(null);
  /** The web page a home shows in place of its blocks, by its address; '' for blocks. */
  protected readonly webPage = computed(() => homeWebPage(this.home.value()?.page));
  protected readonly draftWebPage = signal('');
  /** The app's web pages, offered when a designer chooses what the home shows. */
  protected readonly appPages = signal<{ title: string; route_path: string }[]>([]);
  /** The choice is drawn once the pages are known, so it never shows one page and then another. */
  protected readonly appPagesLoaded = signal(false);
  /** The page itself, fetched as the person, with the same access check as opening it. */
  protected readonly webPageRuntime = resource<BaobabWebPageRuntime, string | undefined>({
    params: () => this.webPage() || undefined, loader: ({ params }) => firstValueFrom(this.http.resolveWebPage(params))
  });
  protected readonly audience = signal<AppHomeLevel>('USER');
  protected readonly saving = signal(false);
  protected readonly dataSource = this.homes.dataSource;
  protected readonly metadata = computed(() => ({ app: this.appId(), user: this.context.actor() }));
  /** False keeps the page off screen while something else is shown in its place. */
  readonly shown = input(true);
  readonly settled = computed(() => !this.home.isLoading() && this.home.value() !== undefined);
  readonly filled = computed(() => Boolean(this.home.value()?.page?.blocks?.length || this.webPage()));
  readonly editing = computed(() => this.draft() !== null);
  readonly ready = computed(() => Boolean(this.home.value()));

  constructor() {
    inject(RealtimeService).documentEvents$.pipe(
      filter(event => event.category === DOCUMENTS_CHANGED_CATEGORY), takeUntilDestroyed()
    ).subscribe(event => this.page()?.changed(block => block.settings?.['document'] === event.documentType));
  }

  customize(): void {
    this.audience.set('USER');
    this.draft.set(this.home.value()?.page ?? emptyHome(this.appId()));
    this.draftWebPage.set(this.webPage());
    if (this.home.value()?.can_design) {
      this.appPagesLoaded.set(false);
      firstValueFrom(this.http.getAppPages(this.appId())).then(pages => this.appPages.set(pages.web_pages), () => this.appPages.set([]))
        .finally(() => this.appPagesLoaded.set(true));
    }
  }

  protected save(): Promise<void> {
    return this.change(this.homes.save(this.appId(), withWebPage(this.draft()!, this.draftWebPage()), this.audience()));
  }

  /** Saving an unchanged copy says the newer version below it was seen. */
  protected keepMine(): Promise<void> {
    const home = this.home.value();
    return home?.page && home.level ? this.change(this.homes.save(this.appId(), home.page, home.level)) : Promise.resolve();
  }

  protected async reset(): Promise<void> {
    const level = this.home.value()?.level;
    if (!level || level === 'APP') return;
    const question = level === 'USER' ? 'Your changes to this page are removed.' : 'Everyone goes back to the page the app came with.';
    if (await firstValueFrom(this.overlay.confirm(question, 'Reset this page?'))) {
      await this.change(this.homes.reset(this.appId(), level));
    }
  }

  protected readonly href = (target: string): string => this.inDesk(target) ? this.location.prepareExternalUrl(target) : target;

  /** Desk's own pages open in place. A portal is an app of its own, so it opens in a new tab. */
  protected follow({ target, block, event }: VfPageOpenEvent): void {
    const mouse = event as MouseEvent;
    if (mouse.ctrlKey || mouse.metaKey || mouse.shiftKey) return;
    const page = block.settings?.['open'] === 'page' ? block.settings['page'] : null;
    if (page && !isWebPage(page)) {
      event.preventDefault();
      window.open(target, '_blank', 'noopener');
      return;
    }
    if (!this.inDesk(target) && !page) return;
    event.preventDefault();
    void this.router.navigateByUrl(target);
  }

  protected hasAppPage(address: string): boolean {
    return this.appPages().some(page => page.route_path === address);
  }

  private inDesk(target: string): boolean {
    return target === `/${DESK_ROUTE}` || target.startsWith(`/${DESK_ROUTE}/`);
  }

  private async change(request: Promise<AppHome>): Promise<void> {
    this.saving.set(true);
    try {
      this.home.set(await request);
      this.draft.set(null);
    } catch {
      // The request layer says what went wrong; the draft stays.
    } finally {
      this.saving.set(false);
    }
  }
}
