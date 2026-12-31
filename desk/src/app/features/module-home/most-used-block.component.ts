import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { catchError, map, of } from 'rxjs';
import { VF_PAGE_BLOCK } from 'vant-flow';

import { UsageService } from '../../core/usage/usage.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { APP_ROUTE, DESK_ROUTE, MODULE_ROUTE } from '../../utils/constants/routes.const';

const APP_HOME = new RegExp(`^/${DESK_ROUTE}/${MODULE_ROUTE}/([^/?#]+)`);

/**
 * The document types the person looking opens most: each person sees their own. On an app's home only that app's
 * types; on Desk's home any. Reads the list Desk already holds, so it adds no request.
 */
@Component({
  selector: 'app-most-used-block',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="vf-page-card px-4 py-3">
      <p class="mb-2 text-sm font-medium text-foreground">{{ host.block().label || 'Most used' }}</p>
      @if (types().length) {
      <div class="flex flex-wrap gap-1.5">
        @for (type of types(); track type.documentType) {
        <a [routerLink]="['/', deskRoute, appRoute, type.documentType]"
          class="rounded-md border border-border bg-background px-2.5 py-1 text-xs text-foreground transition-colors hover:border-brand hover:text-brand">{{ type.label }}</a>
        }
      </div>
      } @else {
      <p class="text-xs text-muted-foreground">The pages you open most will appear here.</p>
      }
    </div>
  `
})
export class MostUsedBlockComponent {
  protected readonly host = inject(VF_PAGE_BLOCK);
  private readonly usage = inject(UsageService);
  private readonly app = APP_HOME.exec(inject(Router).url)?.[1] ?? null;
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  /** Which app each type belongs to, from the summaries Desk has cached; only needed on an app's home. */
  private readonly owners = toSignal(this.app === null ? of(null) : inject(SchemaCacheService).getDocumentSummaries().pipe(
    map(documents => new Map(documents.map(document => [document.resource_name, document.module]))),
    catchError(() => of(new Map<string, string>()))), { initialValue: null });
  protected readonly types = computed(() => {
    const limit = Number(this.host.block().settings?.['limit']) || 8;
    const owners = this.owners();
    const mine = this.usage.mine();
    const shown = this.app === null ? mine : owners === null ? [] : mine.filter(type => owners.get(type.documentType) === this.app);
    return shown.slice(0, Math.min(Math.max(limit, 1), 12));
  });

  constructor() {
    this.usage.loadMine();
  }
}
