import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { recordPageResource } from '../../data-access/api/page-resource';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { Datetime } from '../../shared/ui/datetime/datetime';
import { SYSTEM_METRIC, METRIC_SORTS } from '../../utils/constants/system-metric.const';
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
  private readonly params = toSignal(this.route.paramMap, { requireSync: true });
  private readonly asked = toSignal(this.route.queryParamMap, { requireSync: true });
  readonly sorts = METRIC_SORTS;
  readonly name = computed(() => this.params().get('name') ?? '');
  readonly query = computed(() => (this.asked().get('q') ?? '').slice(0, 200));
  readonly instance = computed(() => (this.asked().get('instance') ?? '').slice(0, 140));
  readonly tags = computed(() => (this.asked().get('tags') ?? '').slice(0, 200));
  readonly sort = computed<string>(() => this.sorts.find(sort => sort.value === this.asked().get('sort'))?.value ?? 'modified_at');
  readonly page = computed(() => Math.max(0, Math.min(100000, Math.floor(Number(this.asked().get('page')) || 1) - 1)));
  readonly pageSize = 25;
  readonly listLink = ['/', DESK_ROUTE, APP_ROUTE, SYSTEM_METRIC];
  readonly defaultLink = ['/', DESK_ROUTE, CORE_DOCUMENTS_ROUTE, SYSTEM_METRIC];
  readonly defaultFormLink = computed(() => [...this.defaultLink, this.name()]);
  private readonly data = recordPageResource(this.name, {
    record: name => this.api.documentRequest(SYSTEM_METRIC, name),
    list: () => this.api.listRequest(SYSTEM_METRIC, {
      limit: this.pageSize, offset: this.page() * this.pageSize, orderBy: this.sort(), order: 'desc', filters: this.filters()
    })
  }, {
    keep: true,
    failure: ({ status }) => status === 403 ? 'You do not have access to Metrics.'
      : status === 404 ? 'This metric is no longer available.' : 'Could not load metrics. Try refreshing.'
  });
  readonly rows = this.data.rows;
  readonly record = this.data.record;
  readonly total = this.data.total;
  readonly busy = this.data.busy;
  readonly error = this.data.error;
  readonly updated = this.data.updated;

  refresh() { this.data.reload(); }

  private filters(): Array<[string, string, string]> {
    const filters: Array<[string, string, string]> = [];
    if (this.query().trim()) filters.push(['metric', 'like', `%${this.query().trim()}%`]);
    if (this.instance().trim()) filters.push(['instance', '=', this.instance().trim()]);
    if (this.tags().trim()) filters.push(['tags', 'like', `%${this.tags().trim()}%`]);
    return filters;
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
