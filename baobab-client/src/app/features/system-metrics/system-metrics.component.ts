import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { combineLatest, firstValueFrom } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { Datetime } from '../../shared/ui/datetime/datetime';
import { SYSTEM_METRIC, METRIC_SUMMARY_FIELDS, METRIC_SORTS } from '../../utils/constants/system-metric.const';
import { APP_ROUTE, CORE_DOCUMENTS_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';

@Component({
  selector: 'app-system-metrics',
  imports: [RouterLink, DatePipe, DecimalPipe, IconComponent, Datetime],
  templateUrl: './system-metrics.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {class: 'flex min-h-0 flex-1 flex-col overflow-auto'}
})
export class SystemMetricsComponent {
  private readonly api = inject(BaobabHttpService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  readonly sorts = METRIC_SORTS;
  readonly name = signal('');
  readonly query = signal('');
  readonly instance = signal('');
  readonly tags = signal('');
  readonly sort = signal<string>('modified_at');
  readonly page = signal(0);
  readonly pageSize = 25;
  readonly rows = signal<BaobabDocument[]>([]);
  readonly record = signal<BaobabDocument | null>(null);
  readonly total = signal<number | null>(null);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly updated = signal<Date | null>(null);
  readonly listLink = ['/', DESK_ROUTE, APP_ROUTE, SYSTEM_METRIC];
  readonly defaultLink = ['/', DESK_ROUTE, CORE_DOCUMENTS_ROUTE, SYSTEM_METRIC];
  readonly defaultFormLink = computed(() => [...this.defaultLink, this.name()]);
  private version = 0;

  constructor() {
    combineLatest([this.route.paramMap, this.route.queryParamMap]).pipe(takeUntilDestroyed(this.destroy)).subscribe(([params, query]) => {
      this.name.set(params.get('name') ?? '');
      this.record.set(null);
      this.query.set((query.get('q') ?? '').slice(0, 200));
      this.instance.set((query.get('instance') ?? '').slice(0, 140));
      this.tags.set((query.get('tags') ?? '').slice(0, 200));
      this.sort.set(this.sorts.some(sort => sort.value === query.get('sort')) ? query.get('sort')! : 'modified_at');
      this.page.set(Math.max(0, Math.min(100000, Math.floor(Number(query.get('page')) || 1) - 1)));
      void this.refresh();
    });
    this.destroy.onDestroy(() => ++this.version);
  }

  async refresh() {
    const version = ++this.version;
    this.busy.set(true);
    try {
      if (this.name()) {
        const record = await firstValueFrom(this.api.getDocument(SYSTEM_METRIC, this.name(), true));
        if (version !== this.version) return;
        this.record.set(record);
      } else {
        const filters: Array<[string, string, string]> = [];
        if (this.query().trim()) filters.push(['metric', 'like', `%${this.query().trim()}%`]);
        if (this.instance().trim()) filters.push(['instance', '=', this.instance().trim()]);
        if (this.tags().trim()) filters.push(['tags', 'like', `%${this.tags().trim()}%`]);
        const result = await firstValueFrom(this.api.getListResult(SYSTEM_METRIC, {
          limit: this.pageSize, offset: this.page() * this.pageSize, orderBy: this.sort(), order: 'desc', filters, fields: METRIC_SUMMARY_FIELDS
        }));
        if (version !== this.version) return;
        this.rows.set(result.rows);
        this.total.set(result.total);
      }
      this.error.set('');
      this.updated.set(new Date());
    } catch (error: unknown) {
      if (version !== this.version) return;
      const status = (error as {status?: number})?.status;
      this.error.set(status === 403 ? 'You do not have access to Metrics.' : status === 404 ? 'This metric is no longer available.' : 'Could not load metrics. Try refreshing.');
      this.rows.set([]); this.record.set(null); this.total.set(null); this.updated.set(null);
    } finally { if (version === this.version) this.busy.set(false); }
  }

  apply(query: string, instance: string, tags: string, sort: string) {
    void this.router.navigate([], {relativeTo: this.route, queryParams: {q: query.trim() || null, instance: instance.trim() || null, tags: tags.trim() || null, sort, page: null}});
  }
  changePage(delta: number) { void this.router.navigate([], {relativeTo: this.route, queryParams: {page: this.page() + delta + 1}, queryParamsHandling: 'merge'}); }
  recordLink(row: BaobabDocument) { return [...this.listLink, this.text(row, 'name')]; }
  text(row: BaobabDocument, key: string): string { return String(row[key] ?? ''); }
  amount(row: BaobabDocument, key: string): number | null {
    const value = row[key];
    return value === null || value === undefined || value === '' || !Number.isFinite(Number(value)) ? null : Number(value);
  }
}
