import { ChangeDetectionStrategy, Component, computed, effect, inject, untracked } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { pageResource, recordPageResource } from '../../data-access/api/page-resource';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { JOB_STATES, DEFAULT_JOB_QUEUE, JOB_RESULT_KIND } from '../../utils/constants/background-job.const';
import { CORE_DOCUMENTS_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { diagnosticText } from '../../utils/helpers/diagnostic-text.helper';
import { durationDisplay } from '../../utils/helpers/duration-display.helper';
import { Datetime } from '../../shared/ui/datetime/datetime';

/** How long the counts above the list stay good while someone filters and pages it. */
const COUNTS_MS = 30_000;

@Component({
  selector: 'app-background-jobs',
  imports: [RouterLink, DatePipe, StatusBadgeComponent, IconComponent, Datetime],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './background-jobs.component.html',
  host: { class: 'flex min-h-0 flex-1 flex-col overflow-auto' }
})
export class BackgroundJobsComponent {
  private readonly api = inject(BaobabHttpService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly params = toSignal(this.route.paramMap, { requireSync: true });
  private readonly asked = toSignal(this.route.queryParamMap, { requireSync: true });
  readonly states = JOB_STATES;
  readonly name = computed(() => this.params().get('name') ?? '');
  readonly status = computed(() => this.states.find(state => state === this.asked().get('status')) ?? '');
  readonly query = computed(() => (this.asked().get('q') ?? '').slice(0, 200));
  readonly searchField = computed(() => ['name', 'label'].find(field => field === this.asked().get('field')) ?? 'job_class');
  readonly page = computed(() => Math.max(0, Math.min(100000, Math.floor(Number(this.asked().get('page')) || 1) - 1)));
  readonly pageSize = 25;
  readonly defaultListLink = ['/', DESK_ROUTE, CORE_DOCUMENTS_ROUTE, 'BackgroundJob'];
  readonly defaultFormLink = computed(() => [...this.defaultListLink, this.name()]);
  readonly duration = durationDisplay;
  readonly resultKind = JOB_RESULT_KIND;
  readonly routeQuery = computed(() => ({ status: this.status() || null, q: this.query() || null, field: this.searchField(), page: this.page() + 1 }));

  private readonly data = recordPageResource(this.name, {
    record: name => this.api.documentRequest('BackgroundJob', name),
    list: () => this.api.listRequest('BackgroundJob', {
      limit: this.pageSize, offset: this.page() * this.pageSize, orderBy: 'created_at', order: 'desc', filters: this.filters()
    })
  }, {
    keep: true,
    failure: ({ status }) => status === 403 ? 'You do not have access to Background Jobs.'
      : status === 404 ? 'This job is no longer available.' : 'Could not load background jobs. Try refreshing.'
  });
  readonly rows = this.data.rows;
  readonly job = this.data.record;
  readonly total = this.data.total;
  readonly busy = this.data.busy;
  readonly error = this.data.error;
  readonly updated = this.data.updated;

  private readonly counted = this.states.map(state => ({ state, jobs: pageResource<BaobabDocument[]>(
    () => this.name() ? undefined : this.api.listRequest('BackgroundJob', { limit: 1, offset: 0, filters: [['status', '=', state]] }),
    { keep: true, failure: () => '' }) }));
  readonly counts = computed((): Record<string, number | null> => Object.fromEntries(this.counted.map(({ state, jobs }) => [state, jobs.total()])));

  constructor() {
    effect(() => {
      this.asked();
      untracked(() => {
        const oldest = Math.min(...this.counted.map(({ jobs }) => jobs.updated()?.getTime() ?? Infinity));
        if (Date.now() - oldest > COUNTS_MS) this.recount();
      });
    });
  }

  refresh() {
    this.data.reload();
    this.recount();
  }

  private recount() { this.counted.forEach(({ jobs }) => jobs.reload()); }

  private filters(): Array<[string, string, string]> {
    const filters: Array<[string, string, string]> = [];
    if (this.status()) filters.push(['status', '=', this.status()]);
    if (this.query().trim()) filters.push([this.searchField(), 'like', `%${this.query().trim()}%`]);
    return filters;
  }

  filter(status: string) { void this.router.navigate([], { relativeTo: this.route, queryParams: { status: status || null, page: null }, queryParamsHandling: 'merge' }); }
  search(query: string, field: string) { void this.router.navigate([], { relativeTo: this.route, queryParams: { q: query.trim() || null, field, page: null }, queryParamsHandling: 'merge' }); }
  changePage(delta: number) { void this.router.navigate([], { relativeTo: this.route, queryParams: { page: this.page() + delta + 1 }, queryParamsHandling: 'merge' }); }
  text(job: BaobabDocument, key: string): string { return String(job[key] ?? ''); }
  progress(job: BaobabDocument): number { return Math.max(0, Math.min(100, Number(job['progress']) || 0)); }
  handler(job: BaobabDocument): string { return `${this.text(job, 'job_class')}.${this.text(job, 'method_name')}`; }
  queueName(job: BaobabDocument): string { return this.text(job, 'queue_name') || DEFAULT_JOB_QUEUE; }
  result(job: BaobabDocument): {kind: string; value?: unknown; documentType?: string; name?: string} | null {
    const value = this.text(job, 'result_json');
    if (!value || value.length > 65536) return null;
    try { const parsed = JSON.parse(value); return parsed && Object.values(JOB_RESULT_KIND).includes(parsed.kind) ? parsed : null; }
    catch { return null; }
  }
  jsonValue(value: unknown): string { return JSON.stringify(value, null, 2) ?? 'null'; }
  preview(value: unknown): string {return diagnosticText(value).text || 'None';}
}
