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
  template: `
    <div class="shrink-0 border-b border-border bg-card px-8 py-4">
      <div class="flex items-center justify-between gap-4">
        <div class="min-w-0">
          <h1 class="truncate text-xl font-semibold tracking-tight text-foreground">{{ title() || 'Report' }}</h1>
          <p class="mt-0.5 truncate text-xs text-muted-foreground">{{ meta() }}</p>
        </div>
        <div class="flex shrink-0 items-center gap-1">
          @if (filters().length) {
            <div class="relative" data-report-popover>
              <button type="button" (click)="toggle('filters')" title="Filters" aria-label="Filters"
                class="relative flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
                [class.bg-accent]="open() === 'filters'">
                <bb-icon name="filter" [size]="16"></bb-icon>
                @if (chips().length) {
                  <span class="absolute -right-0.5 -top-0.5 flex h-4 min-w-4 items-center justify-center rounded-full bg-brand px-1 text-[10px] font-semibold text-brand-foreground">{{ chips().length }}</span>
                }
              </button>
              @if (open() === 'filters') {
                <form class="absolute right-0 top-10 z-20 w-80 space-y-3 rounded-lg border border-border bg-card p-3 shadow-lg"
                  (submit)="$event.preventDefault(); open.set(''); run()">
                  <p class="text-xs font-semibold text-foreground">Filters</p>
                  @for (filter of filters(); track filter.fieldname) {
                    <label class="flex flex-col gap-1 text-xs">
                      <span class="text-muted-foreground">{{ filterLabel(filter) }}@if (filter.required) {<span class="text-destructive"> *</span>}</span>
                      @switch (filter.fieldtype) {
                        @case ('Check') {
                          <select class="bb-select h-8" [value]="text(filter.fieldname)" (change)="set(filter.fieldname, $any($event.target).value)">
                            <option value="">Any</option><option value="1">Yes</option><option value="0">No</option>
                          </select>
                        }
                        @case ('Select') {
                          <select class="bb-select h-8" [value]="text(filter.fieldname)" (change)="set(filter.fieldname, $any($event.target).value)">
                            <option value="">Any</option>
                            @for (choice of choices(filter); track choice) { <option [value]="choice">{{ choice }}</option> }
                          </select>
                        }
                        @case ('Link') {
                          <span class="relative">
                            <input class="bb-input h-8 w-full" [value]="linkTitle(filter.fieldname)" autocomplete="off"
                              [placeholder]="'Search ' + (filter.options || '')" (input)="searchLink(filter, $any($event.target).value)"
                              (focus)="searchLink(filter, linkTitle(filter.fieldname))" (blur)="closeLink(filter)">
                            @if (openLink() === filter.fieldname && (linkOptions()[filter.fieldname] ?? []).length) {
                              <ul class="absolute z-30 mt-1 max-h-60 w-full overflow-auto rounded-md border border-border bg-card py-1 shadow-md" role="listbox">
                                @for (option of linkOptions()[filter.fieldname]; track option.id) {
                                  <li role="option" class="cursor-pointer px-3 py-1.5 hover:bg-accent" (mousedown)="$event.preventDefault(); pickLink(filter, option)">
                                    <span class="block truncate">{{ option.title }}</span>
                                    @if (option.name && option.title !== option.name) { <span class="block truncate text-[11px] text-muted-foreground">{{ option.name }}</span> }
                                  </li>
                                }
                              </ul>
                            }
                          </span>
                        }
                        @default {
                          <input class="bb-input h-8" [type]="inputType(filter.fieldtype)" [value]="text(filter.fieldname)"
                            (input)="set(filter.fieldname, $any($event.target).value)">
                        }
                      }
                    </label>
                  }
                  <div class="flex items-center justify-between pt-1">
                    <button type="button" class="text-[11px] font-medium text-muted-foreground hover:text-foreground" (click)="clearAll()">Clear all</button>
                    <button type="submit" class="bb-btn bb-btn-primary" [disabled]="busy()">Run</button>
                  </div>
                </form>
              }
            </div>
          }
          <button type="button" (click)="run()" [disabled]="busy()" title="Run again" aria-label="Run again"
            class="flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground">
            <bb-icon name="refresh-cw" [size]="16"></bb-icon>
          </button>
          <div class="relative" data-report-popover>
            <button type="button" (click)="toggle('export')" title="Export" aria-label="Export"
              class="flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
              [class.bg-accent]="open() === 'export'">
              <bb-icon name="download" [size]="16"></bb-icon>
            </button>
            @if (open() === 'export') {
              <div class="absolute right-0 top-10 z-20 w-72 rounded-lg border border-border bg-card p-3 shadow-lg">
                <p class="mb-2 text-xs font-semibold text-foreground">Export {{ chips().length ? 'with the filters shown' : 'every row' }}</p>
                <div class="space-y-1.5">
                  @for (format of formats; track format.value) {
                    <button type="button" class="flex w-full items-start gap-2 rounded-md border border-border px-3 py-2 text-left hover:bg-accent"
                      [disabled]="exporting()" (click)="export(format.value)">
                      <span class="w-12 text-xs font-semibold text-foreground">{{ format.label }}</span>
                      <span class="text-[11px] text-muted-foreground">{{ format.hint }}</span>
                    </button>
                  }
                </div>
                <p class="mt-2 text-[11px] text-muted-foreground">The file comes in a notification when it is ready.</p>
              </div>
            }
          </div>
          <div class="relative" data-report-popover>
            <button type="button" (click)="toggle('schedule')" title="Schedule" aria-label="Schedule"
              class="flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
              [class.bg-accent]="open() === 'schedule'">
              <bb-icon name="calendar-clock" [size]="16"></bb-icon>
            </button>
            @if (open() === 'schedule') {
              <div class="absolute right-0 top-10 z-20 w-72 rounded-lg border border-border bg-card p-3 shadow-lg">
                <p class="text-xs font-semibold text-foreground">Send this report on a schedule</p>
                <p class="mt-1 text-[11px] text-muted-foreground">With {{ chips().length ? 'the filters shown' : 'every row' }}. You choose when, the file and who gets it next.</p>
                <button type="button" class="bb-btn bb-btn-primary mt-2 w-full" [disabled]="scheduling()" (click)="schedule()">New schedule</button>
                <a class="mt-2 block text-center text-xs text-brand hover:underline" [routerLink]="['/desk/documents', 'ReportSchedule']"
                  [queryParams]="{ filters: schedulesFilter() }">This report's schedules</a>
              </div>
            }
          </div>
          @if (source() === 'Query') {
            <a [routerLink]="['/desk/reports', name, 'builder']" title="Edit in the builder" aria-label="Edit in the builder"
              class="flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground">
              <bb-icon name="pencil-ruler" [size]="16"></bb-icon>
            </a>
          }
          <a [routerLink]="formLink()" title="Report settings" aria-label="Report settings"
            class="flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground">
            <bb-icon name="settings" [size]="16"></bb-icon>
          </a>
        </div>
      </div>
    </div>

    @if (chips().length || stale()) {
      <div class="flex shrink-0 flex-wrap items-center gap-1.5 border-b border-border bg-card px-8 py-2">
        @for (chip of chips(); track chip.fieldname) {
          <span class="inline-flex items-center gap-1 rounded-full border border-border bg-muted/50 py-0.5 pl-2.5 pr-1 text-[11px] text-foreground">
            {{ chip.label }}
            <button type="button" (click)="removeFilter(chip.fieldname)" title="Remove filter" aria-label="Remove filter"
              class="flex h-4 w-4 items-center justify-center rounded-full text-muted-foreground hover:bg-accent hover:text-foreground">
              <bb-icon name="x" [size]="10"></bb-icon>
            </button>
          </span>
        }
        @if (chips().length) {
          <button type="button" (click)="clearAll(); run()" class="ml-1 text-[11px] font-medium text-muted-foreground hover:text-foreground">Clear all</button>
        }
        @if (stale()) {
          <span class="ml-auto inline-flex items-center gap-2 text-[11px] text-amber-700">
            Filters changed: the rows are from the last run.
            <button type="button" class="font-semibold underline" (click)="run()">Run again</button>
          </span>
        }
      </div>
    }

    @if (message()) {
      <div class="shrink-0 border-b border-border px-8 py-2 text-xs" [class.bg-destructive/5]="failed()" [class.text-destructive]="failed()"
        [class.text-foreground]="!failed()" role="status">
        {{ message() }}
        @if (exportJob()) { <a class="ml-2 font-medium text-brand hover:underline" [routerLink]="['/desk/app/BackgroundJob', exportJob()]">View the job</a> }
      </div>
    }

    <div class="min-h-0 flex-1 overflow-auto bg-card">
      @if (page(); as result) {
        <table class="min-w-full text-xs">
          <thead class="sticky top-0 z-10">
            <tr class="border-b border-border bg-card">
              @for (column of result.columns; track column) {
                <th class="whitespace-nowrap px-3 py-3 text-[11px] font-semibold uppercase tracking-wide text-muted-foreground first:pl-8"
                  [class.text-right]="numeric(column)" [class.text-left]="!numeric(column)">{{ heading(column) }}</th>
              }
            </tr>
          </thead>
          <tbody class="divide-y divide-border">
            @for (row of result.rows; track $index) {
              <tr class="transition-colors hover:bg-accent">
                @for (column of result.columns; track column; let first = $first) {
                  <td class="px-3 py-2.5 first:pl-8" [class.text-right]="isNumber(row[column])"
                    [class.tabular-nums]="isNumber(row[column])" [class.text-foreground]="first || isNumber(row[column])"
                    [class.font-medium]="first" [class.text-muted-foreground]="!first && !isNumber(row[column])">
                    @if (isStatus(column) && row[column]) {
                      <bb-status-badge [label]="show(row[column])"></bb-status-badge>
                    } @else {
                      {{ show(row[column]) }}
                    }
                  </td>
                }
              </tr>
            } @empty {
              <tr>
                <td [attr.colspan]="result.columns.length || 1" class="px-4 py-16 text-center">
                  <p class="text-sm font-medium text-foreground">No rows match.</p>
                  @if (chips().length) {
                    <button type="button" (click)="clearAll(); run()" class="mt-2 text-sm font-medium text-brand hover:underline">Clear filters</button>
                  }
                </td>
              </tr>
            }
          </tbody>
          @if (totals(); as sums) {
            @if (result.rows.length) {
              <tfoot class="sticky bottom-0 bg-card">
                <tr class="border-t-2 border-border">
                  @for (column of result.columns; track column; let first = $first) {
                    <td class="px-3 py-2.5 text-xs font-semibold text-foreground first:pl-8" [class.text-right]="isNumber(sums[column])"
                      [class.tabular-nums]="isNumber(sums[column])">
                      {{ sums[column] !== undefined && sums[column] !== null ? show(sums[column]) : (first ? 'Total, all rows' : '') }}</td>
                  }
                </tr>
              </tfoot>
            }
          }
        </table>
      } @else if (busy()) {
        <div class="space-y-3 px-8 py-6">
          @for (_row of [1, 2, 3, 4, 5]; track _row) {
            <div class="grid grid-cols-5 gap-3">
              @for (_cell of [1, 2, 3, 4, 5]; track _cell) { <div class="h-8 rounded-md bg-muted/70"></div> }
            </div>
          }
        </div>
      } @else if (needsFilters()) {
        <div class="px-8 py-16 text-center">
          <p class="text-sm font-medium text-foreground">Fill in the filters to run this report.</p>
          <button type="button" class="mt-2 text-sm font-medium text-brand hover:underline" (click)="open.set('filters')">Open filters</button>
        </div>
      }
    </div>

    @if (page()?.rows?.length) {
      <div class="sticky bottom-0 z-10 flex shrink-0 items-center justify-between border-t border-border bg-card px-8 py-3">
        <span class="text-xs font-medium text-foreground">
          {{ offset() + 1 }}–{{ offset() + (page()?.rows?.length ?? 0) }}@if (total() !== null) { of {{ total()!.toLocaleString() }} }
        </span>
        <div class="flex items-center gap-2">
          <button type="button" class="bb-btn" [disabled]="busy() || offset() === 0" (click)="page$(offset() - pageSize)">Prev</button>
          <button type="button" class="bb-btn" [disabled]="busy() || !page()?.more" (click)="page$(offset() + pageSize)">Next</button>
        </div>
      </div>
    }
  `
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
      : ['Int', 'Float', 'Currency'].includes(fieldtype) ? 'number' : 'text';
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
