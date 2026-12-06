import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { combineLatest, firstValueFrom } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { JOB_STATES, DEFAULT_JOB_QUEUE, JOB_RESULT_KIND } from '../../utils/constants/background-job.const';
import { CORE_DOCUMENTS_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { diagnosticText } from '../../utils/helpers/diagnostic-text.helper';
import { durationDisplay } from '../../utils/helpers/duration-display.helper';
import { Datetime } from '../../shared/ui/datetime/datetime';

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
  private readonly destroy = inject(DestroyRef);
  readonly states = JOB_STATES;
  readonly rows = signal<BaobabDocument[]>([]);
  readonly job = signal<BaobabDocument | null>(null);
  readonly counts = signal<Record<string, number | null>>({});
  readonly total = signal<number | null>(null);
  readonly name = signal('');
  readonly status = signal('');
  readonly query = signal('');
  readonly searchField = signal('job_class');
  readonly page = signal(0);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly updated = signal<Date | null>(null);
  private version = 0;
  private countsAt = 0;
  readonly pageSize = 25;
  readonly defaultListLink = ['/', DESK_ROUTE, CORE_DOCUMENTS_ROUTE, 'BackgroundJob'];
  readonly defaultFormLink = computed(() => [...this.defaultListLink, this.name()]);
  readonly duration = durationDisplay;
  readonly resultKind = JOB_RESULT_KIND;
  readonly routeQuery = computed(() => ({ status: this.status() || null, q: this.query() || null, field: this.searchField(), page: this.page() + 1 }));

  constructor() {
    combineLatest([this.route.paramMap, this.route.queryParamMap]).pipe(takeUntilDestroyed(this.destroy)).subscribe(([params, query]) => {
      const previous = this.name();
      this.name.set(params.get('name') ?? '');
      if (previous !== this.name()) this.job.set(null);
      this.status.set(this.states.some(state => state === query.get('status')) ? query.get('status')! : '');
      this.query.set((query.get('q') ?? '').slice(0, 200));
      this.searchField.set(['name','label'].includes(query.get('field') ?? '') ? query.get('field')! : 'job_class');
      this.page.set(Math.max(0, Math.min(100000, Math.floor(Number(query.get('page')) || 1) - 1)));
      void this.refresh();
    });
    this.destroy.onDestroy(() => ++this.version);
  }

  async refresh(forceCounts = false) {
    const version = ++this.version;
    this.busy.set(true);
    try {
      if (this.name()) {
        const job = await firstValueFrom(this.api.getDocument('BackgroundJob', this.name(), true));
        if (version !== this.version) return;
        this.job.set(job);
      } else {
        const filters: Array<[string, string, string]> = [];
        if (this.status()) filters.push(['status', '=', this.status()]);
        if (this.query().trim()) filters.push([this.searchField(), 'like', `%${this.query().trim()}%`]);
        const result = await firstValueFrom(this.api.getListResult('BackgroundJob', {
          limit: this.pageSize, offset: this.page() * this.pageSize, orderBy: 'created_at', order: 'desc', filters
        }));
        if (version !== this.version) return;
        this.rows.set(result.rows); this.total.set(result.total);
        if (forceCounts || Date.now() - this.countsAt > 30000) {
          const counts = await Promise.all(this.states.map(async status => {
            const result = await firstValueFrom(this.api.getListResult('BackgroundJob', {
              limit: 1, offset: 0, filters: [['status', '=', status]]
            }));
            return [status, result.total] as const;
          }));
          if (version !== this.version) return;
          this.counts.set(Object.fromEntries(counts)); this.countsAt = Date.now();
        }
      }
      this.error.set(''); this.updated.set(new Date());
    } catch (error: unknown) {
      if (version !== this.version) return;
      const status = (error as { status?: number })?.status;
      this.error.set(status === 403 ? 'You do not have access to Background Jobs.' : status === 404 ? 'This job is no longer available.' : 'Could not load background jobs. Try refreshing.');
      this.job.set(null); this.rows.set([]); this.counts.set({}); this.total.set(null); this.updated.set(null);
    } finally { if (version === this.version) this.busy.set(false); }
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
