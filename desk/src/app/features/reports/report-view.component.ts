import { HttpClient } from '@angular/common/http';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { ChangeDetectionStrategy, Component, HostListener, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { BbIcon, BbStatusBadge } from '@baobab/ui-angular';
import { firstValueFrom } from 'rxjs';

import { BrowserAuth } from '../../core/auth/browser-auth';
import { BaobabLinkDataSourceService } from '../document-view/baobab-link-data-source.service';

/** One field to fill in before the report runs, as the server describes it. */
export interface ReportFilterField {
  fieldname: string;
  label?: string;
  fieldtype: string;
  options?: string;
  required?: boolean;
  default?: unknown;
}

interface ReportPage {
  columns: string[];
  rows: Array<Record<string, unknown>>;
  /** Counted for the first page only. */
  total?: number | null;
  totals?: Record<string, unknown> | null;
  more?: boolean;
  labels?: Record<string, string> | null;
}

interface ReportSummary {
  title?: string;
  description?: string;
  source?: string;
  filters?: ReportFilterField[];
}

const PAGE = 50;

/**
 * A saved report, laid out like a Desk list: the title and row count, icon buttons for filters, export and the
 * builder, chips for the filters applied, the rows, and the pager. Exports run on the server as background jobs; the
 * person is told in their inbox when the file is ready.
 */
@Component({
  selector: 'bb-report-view',
  imports: [BbIcon, BbStatusBadge, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex min-h-0 flex-1 flex-col overflow-hidden' },
  templateUrl: './report-view.component.html'
})
export class ReportViewComponent {
  private readonly http = inject(HttpClient);
  /** The same record search as a form's Link field, so the filter holds the record's id, as Link fields store it. */
  private readonly links = inject(BaobabLinkDataSourceService);
  readonly name = inject(ActivatedRoute).snapshot.paramMap.get('name') ?? '';

  readonly pageSize = PAGE;
  readonly formats = [
    { value: 'csv', label: 'CSV', hint: 'Every row, as plain data' },
    { value: 'xlsx', label: 'Excel', hint: 'Every row, with headings and the total line' },
    { value: 'pdf', label: 'PDF', hint: 'Up to 5,000 rows to print, with the filters used' }
  ];
  readonly title = signal('');
  readonly description = signal('');
  readonly source = signal('');
  readonly filters = signal<ReportFilterField[]>([]);
  readonly values = signal<Record<string, unknown>>({});
  readonly linkOptions = signal<Record<string, Array<{ id: string; title: string; name?: string }>>>({});
  private readonly linkTitles = signal<Record<string, string>>({});
  readonly page = signal<ReportPage | null>(null);
  /** Kept from the first page: later pages don't recount. */
  readonly total = signal<number | null>(null);
  readonly totals = signal<Record<string, unknown> | null>(null);
  private readonly labels = signal<Record<string, string>>({});
  /** The filters the rows on screen came from; exports and paging use these, not what is typed since. */
  private readonly lastRun = signal<Record<string, unknown> | null>(null);
  readonly stale = computed(() => this.lastRun() !== null && JSON.stringify(this.sent()) !== JSON.stringify(this.lastRun()));
  readonly offset = signal(0);
  readonly busy = signal(false);
  readonly message = signal('');
  readonly failed = signal(false);
  readonly exporting = signal(false);
  readonly exportJob = signal('');
  readonly open = signal<'' | 'filters' | 'export' | 'schedule'>('');
  readonly openLink = signal('');
  readonly formLink = computed(() => ['/desk/app/Report', this.name]);
  readonly needsFilters = computed(() => this.filters().some(filter => filter.required && empty(this.values()[filter.fieldname])));
  readonly meta = computed(() => {
    const parts: string[] = [];
    if (this.total() !== null) parts.push(`${this.total()!.toLocaleString()} ${this.total() === 1 ? 'row' : 'rows'}`);
    if (this.description()) parts.push(this.description());
    return parts.join(' · ') || 'Report';
  });
  /** The filters of the last run, as people read them: "Status: Paid", with a Link's title. */
  readonly chips = computed(() => {
    const run = this.lastRun() ?? {};
    return this.filters().filter(filter => !empty(run[filter.fieldname]))
      .map(filter => ({ fieldname: filter.fieldname, label: `${this.filterLabel(filter)}: ${this.shown(filter, run[filter.fieldname])}` }));
  });
  private readonly numericColumns = computed(() => {
    const rows = this.page()?.rows ?? [];
    return new Set((this.page()?.columns ?? []).filter(column => rows.some(row => typeof row[column] === 'number')));
  });
  private linkTimer: ReturnType<typeof setTimeout> | undefined;

  constructor() {
    void this.load();
  }

  @HostListener('document:mousedown', ['$event'])
  protected closePopovers(event: MouseEvent): void {
    if (this.open() && !(event.target as HTMLElement | null)?.closest('[data-report-popover]')) this.open.set('');
  }

  toggle(which: 'filters' | 'export' | 'schedule'): void {
    this.open.set(this.open() === which ? '' : which);
  }

  private async load(): Promise<void> {
    this.busy.set(true);
    try {
      const about = await firstValueFrom(this.http.get<ReportSummary>(`/api/reports/${encodeURIComponent(this.name)}`));
      const filters = about?.filters ?? [];
      this.title.set(String(about?.title ?? ''));
      this.description.set(String(about?.description ?? ''));
      this.source.set(String(about?.source ?? ''));
      this.filters.set(filters);
      const initial: Record<string, unknown> = {};
      for (const filter of filters) if (filter.default !== undefined && filter.default !== null) initial[filter.fieldname] = filter.default;
      this.values.set(initial);
      this.busy.set(false);
      if (this.needsFilters()) this.open.set('filters');
      else await this.run();
    } catch (error) {
      this.busy.set(false);
      this.fail(error);
    }
  }

  /** Runs the report with the filters as typed now, from the first page. */
  async run(): Promise<void> {
    const missing = this.filters().find(filter => filter.required && empty(this.values()[filter.fieldname]));
    if (missing) {
      this.failed.set(true);
      this.message.set(`${this.filterLabel(missing)} is required.`);
      this.open.set('filters');
      return;
    }
    await this.fetch(this.sent(), 0);
  }

  /** Another page of the last run, with the same filters. */
  async page$(offset: number): Promise<void> {
    await this.fetch(this.lastRun() ?? this.sent(), Math.max(0, offset));
  }

  private async fetch(filters: Record<string, unknown>, offset: number): Promise<void> {
    this.busy.set(true);
    this.message.set('');
    this.failed.set(false);
    this.exportJob.set('');
    try {
      const result = await firstValueFrom(this.http.post<ReportPage>(`/api/reports/${encodeURIComponent(this.name)}/rows`,
        // The report shows what went wrong above its table, so no toast as well.
        { filters, offset, limit: PAGE }, { context: silentHttpContext() }));
      this.offset.set(offset);
      this.page.set(result);
      if (offset === 0) {
        this.total.set(typeof result.total === 'number' ? result.total : null);
        this.totals.set(result.totals ?? null);
        this.labels.set(result.labels ?? {});
        this.lastRun.set(filters);
      }
    } catch (error) {
      // Rows from an earlier run would look like this run's answer.
      this.page.set(null);
      this.total.set(null);
      this.totals.set(null);
      this.lastRun.set(null);
      this.fail(error);
    } finally {
      this.busy.set(false);
    }
  }

  readonly scheduling = signal(false);
  private readonly router = inject(Router);
  private readonly auth = inject(BrowserAuth);
  private me(): string { const user = this.auth.user(); return user?.email || user?.username || ''; }
  readonly schedulesFilter = computed(() => JSON.stringify([['report', '=', this.name]]));

  /**
   * Makes a schedule for this report, turned off, with the filters changed from their defaults (a default such as
   * @today-30 then moves with each run), and opens it to choose when and who.
   */
  async schedule(): Promise<void> {
    if (this.scheduling()) return;
    this.scheduling.set(true);
    this.open.set('');
    try {
      const values = this.lastRun() ?? this.sent();
      const changed: Record<string, unknown> = {};
      for (const filter of this.filters()) {
        const value = values[filter.fieldname];
        if (!empty(value) && JSON.stringify(value) !== JSON.stringify(filter.default ?? '')) changed[filter.fieldname] = value;
      }
      const created = await firstValueFrom(this.http.post<Record<string, unknown>>('/api/document/ReportSchedule', {
        title: `${this.title() || 'Report'}, every day`,
        report: this.name,
        enabled: 0,
        frequency: 'Every day',
        at_time: '07:00',
        format: 'Excel',
        send_when: 'Every time',
        filter_values: Object.keys(changed).length ? JSON.stringify(changed, null, 2) : ''
      }));
      const name = String(created?.['name'] ?? created?.['id'] ?? '');
      if (name) await this.router.navigate(['/desk/documents', 'ReportSchedule', name]);
    } catch (error) {
      this.fail(error);
    } finally {
      this.scheduling.set(false);
    }
  }

  async export(format: string): Promise<void> {
    if (this.exporting()) return;
    this.exporting.set(true);
    this.open.set('');
    try {
      const filters = this.lastRun() ?? this.sent();
      const started = await firstValueFrom(this.http.post<{ job?: string }>(`/api/reports/${encodeURIComponent(this.name)}/export`, { filters, format }));
      this.failed.set(false);
      this.exportJob.set(started?.job ?? '');
      this.message.set(this.stale()
        ? 'Export started with the filters of the last run. The file comes in a notification when it is ready.'
        : 'Export started. The file comes in a notification when it is ready.');
    } catch (error) {
      this.fail(error);
    } finally {
      this.exporting.set(false);
    }
  }

  set(fieldname: string, value: unknown): void {
    this.values.update(values => ({ ...values, [fieldname]: value }));
  }

  removeFilter(fieldname: string): void {
    this.set(fieldname, '');
    this.linkTitles.update(titles => ({ ...titles, [fieldname]: '' }));
    void this.run();
  }

  clearAll(): void {
    this.values.set(Object.fromEntries(this.filters().map(filter => [filter.fieldname, ''])));
    this.linkTitles.set({});
  }

  filterLabel(filter: ReportFilterField): string {
    return filter.label || this.humanize(filter.fieldname);
  }

  text(fieldname: string): string {
    const value = this.values()[fieldname];
    return value === undefined || value === null ? '' : String(value);
  }

  choices(filter: ReportFilterField): string[] {
    return String(filter.options ?? '').split('\n').map(choice => choice.trim()).filter(Boolean);
  }

  inputType(fieldtype: string): string {
    return fieldtype === 'Date' ? 'date' : fieldtype === 'Datetime' ? 'datetime-local'
      : ['Int', 'Float', 'Currency', 'Percent', 'Duration'].includes(fieldtype) ? 'number' : 'text';
  }

  linkTitle(fieldname: string): string {
    return this.linkTitles()[fieldname] ?? this.text(fieldname);
  }

  searchLink(filter: ReportFilterField, text: string): void {
    if (!filter.options) return;
    this.openLink.set(filter.fieldname);
    this.linkTitles.update(titles => ({ ...titles, [filter.fieldname]: text }));
    // Typing changes the choice: the filter holds an id only once one is picked from the list.
    this.set(filter.fieldname, '');
    clearTimeout(this.linkTimer);
    this.linkTimer = setTimeout(async () => {
      const found = await this.links.findRecords(filter.options!, text, 20).catch(() => []);
      this.linkOptions.update(options => ({
        ...options,
        [filter.fieldname]: found.map(record => ({ id: record.id, title: record.title || record.name, name: record.name }))
      }));
    }, 200);
  }

  pickLink(filter: ReportFilterField, option: { id: string; title: string }): void {
    this.set(filter.fieldname, option.id);
    this.linkTitles.update(titles => ({ ...titles, [filter.fieldname]: option.title }));
    this.openLink.set('');
  }

  closeLink(filter: ReportFilterField): void {
    if (this.openLink() === filter.fieldname) this.openLink.set('');
    // Text that matches no picked record means no filter, shown as empty rather than silently ignored.
    if (empty(this.values()[filter.fieldname])) this.linkTitles.update(titles => ({ ...titles, [filter.fieldname]: '' }));
  }

  numeric(column: string): boolean {
    return this.numericColumns().has(column);
  }

  isNumber(value: unknown): boolean {
    return typeof value === 'number';
  }

  isStatus(column: string): boolean {
    return /(^|_|\.)(status|state)$/.test(column);
  }

  heading(column: string): string {
    return this.labels()[column] ?? this.humanize(column);
  }

  show(value: unknown): string {
    if (value === null || value === undefined) return '';
    if (typeof value === 'number') {
      if (Number.isInteger(value)) return value.toLocaleString();
      // Small values such as rates keep their digits instead of reading 0.
      return Math.abs(value) < 0.01 ? String(Number(value.toPrecision(6))) : value.toLocaleString(undefined, { maximumFractionDigits: 2 });
    }
    if (typeof value === 'boolean') return value ? 'Yes' : 'No';
    return String(value);
  }

  private shown(filter: ReportFilterField, value: unknown): string {
    if (filter.fieldtype === 'Check') return String(value) === '1' || value === true ? 'Yes' : 'No';
    if (filter.fieldtype === 'Link') return this.linkTitles()[filter.fieldname] || String(value);
    return String(value);
  }

  private humanize(name: string): string {
    return name.replace(/[._]+/g, ' ').replace(/^./, first => first.toUpperCase());
  }

  /** Every filter, empty ones as '': the server applies a default only to a filter left out, so a cleared default stays cleared. */
  private sent(): Record<string, unknown> {
    const values = this.values();
    return Object.fromEntries(this.filters().map(filter => [filter.fieldname, empty(values[filter.fieldname]) ? '' : values[filter.fieldname]]));
  }

  private fail(error: unknown): void {
    this.failed.set(true);
    const body = (error as { error?: { detail?: string; message?: string } })?.error;
    this.message.set(body?.detail ?? body?.message ?? 'The report could not run.');
  }
}

function empty(value: unknown): boolean {
  return value === undefined || value === null || value === '';
}
