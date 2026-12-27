import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { BbIcon } from '@baobab/ui-angular';
import { firstValueFrom } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { DOCUMENT_TYPE_API_PREFIX } from '../../utils/constants/api-endpoints.const';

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
  filters?: ReportFilterField[];
}

const PAGE = 50;

/**
 * A saved report: its filters, then a page of its rows with totals over the whole report. Exports run on the server
 * as background jobs; the person is told in their inbox when the file is ready.
 */
@Component({
  selector: 'bb-report-view',
  imports: [BbIcon, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex h-full min-h-0 flex-col' },
  template: `
    <header class="flex flex-wrap items-center gap-3 border-b border-border px-4 py-2">
      <a [routerLink]="formLink()" class="text-sm text-muted-foreground hover:text-foreground" title="Back to the Report form"
        aria-label="Back to the Report form"><bb-icon name="chevron-left" [size]="14"></bb-icon></a>
      <div class="min-w-0">
        <h1 class="truncate text-sm font-semibold">{{ title() || 'Report' }}</h1>
        @if (description()) { <p class="truncate text-xs text-muted-foreground">{{ description() }}</p> }
      </div>
      <span class="ml-auto flex items-center gap-2">
        <span class="text-xs text-muted-foreground">Export</span>
        @for (format of formats; track format.value) {
          <button type="button" class="bb-btn" [disabled]="busy() || exporting()" (click)="export(format.value)" [title]="format.hint">{{ format.label }}</button>
        }
      </span>
    </header>
    @if (filters().length) {
      <form class="flex flex-wrap items-end gap-3 border-b border-border px-4 py-3" (submit)="$event.preventDefault(); run(0)">
        @for (filter of filters(); track filter.fieldname) {
          <label class="flex flex-col gap-1 text-xs">
            <span class="text-muted-foreground">{{ filter.label || filter.fieldname }}@if (filter.required) {<span class="text-destructive"> *</span>}</span>
            @switch (filter.fieldtype) {
              @case ('Check') {
                <select class="bb-select h-8 w-28" [value]="text(filter.fieldname)" (change)="set(filter.fieldname, $any($event.target).value)">
                  <option value="">Any</option><option value="1">Yes</option><option value="0">No</option>
                </select>
              }
              @case ('Select') {
                <select class="bb-select h-8 w-44" [value]="text(filter.fieldname)" (change)="set(filter.fieldname, $any($event.target).value)">
                  <option value="">Any</option>
                  @for (choice of choices(filter); track choice) { <option [value]="choice">{{ choice }}</option> }
                </select>
              }
              @case ('Link') {
                <span class="relative">
                  <input class="bb-input h-8 w-52" [value]="linkTitle(filter.fieldname)" autocomplete="off"
                    [placeholder]="'Search ' + (filter.options || '')" (input)="searchLink(filter, $any($event.target).value)"
                    (focus)="searchLink(filter, linkTitle(filter.fieldname))" (blur)="closeLink(filter)">
                  @if (openLink() === filter.fieldname && (linkOptions()[filter.fieldname] ?? []).length) {
                    <ul class="absolute z-20 mt-1 max-h-60 w-64 overflow-auto rounded-md border border-border bg-background py-1 shadow-md" role="listbox">
                      @for (option of linkOptions()[filter.fieldname]; track option.id) {
                        <li role="option" class="cursor-pointer px-3 py-1.5 hover:bg-accent" (mousedown)="$event.preventDefault(); pickLink(filter, option)">
                          <span class="block truncate">{{ option.title }}</span>
                          @if (option.title !== option.id) { <span class="block truncate text-[11px] text-muted-foreground">{{ option.id }}</span> }
                        </li>
                      }
                    </ul>
                  }
                </span>
              }
              @default {
                <input class="bb-input h-8 w-44" [type]="inputType(filter.fieldtype)" [value]="text(filter.fieldname)"
                  (input)="set(filter.fieldname, $any($event.target).value)">
              }
            }
          </label>
        }
        <button type="submit" class="bb-btn bb-btn-primary" [disabled]="busy()">{{ stale() ? 'Run again' : 'Run' }}</button>
        @if (stale()) { <span class="self-center text-xs text-amber-700">Filters changed: the rows below are for the last run.</span> }
      </form>
    }
    @if (message()) {
      <p class="border-b border-border px-4 py-2 text-sm" [class.text-destructive]="failed()" role="status">{{ message() }}
        @if (exportJob()) { <a class="ml-2 underline" [routerLink]="['/desk/app/BackgroundJob', exportJob()]">View the job</a> }
      </p>
    }
    <div class="min-h-0 flex-1 overflow-auto">
      @if (page(); as result) {
        @if (result.rows.length) {
          <table class="w-full border-collapse text-sm">
            <thead class="sticky top-0 bg-background">
              <tr>
                @for (column of result.columns; track column) {
                  <th class="border-b border-border px-3 py-2 text-left text-xs font-medium text-muted-foreground" [class.text-right]="numeric(column)">{{ heading(column) }}</th>
                }
              </tr>
            </thead>
            <tbody>
              @for (row of result.rows; track $index) {
                <tr class="hover:bg-accent/40">
                  @for (column of result.columns; track column) {
                    <td class="border-b border-border px-3 py-1.5" [class.text-right]="isNumber(row[column])">{{ show(row[column]) }}</td>
                  }
                </tr>
              }
            </tbody>
            @if (totals(); as sums) {
              <tfoot>
                <tr class="font-medium">
                  @for (column of result.columns; track column; let first = $first) {
                    <td class="border-t-2 border-border px-3 py-2" [class.text-right]="isNumber(sums[column])">
                      {{ sums[column] !== undefined && sums[column] !== null ? show(sums[column]) : (first ? 'Total, all rows' : '') }}</td>
                  }
                </tr>
              </tfoot>
            }
          </table>
        } @else {
          <p class="px-4 py-8 text-center text-sm text-muted-foreground">No rows match.</p>
        }
      } @else if (busy()) {
        <p class="px-4 py-8 text-center text-sm text-muted-foreground">Running…</p>
      }
    </div>
    @if (page()?.rows?.length) {
      <footer class="flex items-center gap-3 border-t border-border px-4 py-2 text-xs text-muted-foreground">
        <span>{{ offset() + 1 }}–{{ offset() + (page()?.rows?.length ?? 0) }}@if (total() !== null) { of {{ total()!.toLocaleString() }} }</span>
        <span class="ml-auto flex gap-2">
          <button type="button" class="bb-btn" [disabled]="busy() || offset() === 0" (click)="page$(offset() - pageSize)">Previous</button>
          <button type="button" class="bb-btn" [disabled]="busy() || !page()?.more" (click)="page$(offset() + pageSize)">Next</button>
        </span>
      </footer>
    }
  `
})
export class ReportViewComponent {
  private readonly http = inject(HttpClient);
  private readonly api = inject(BaobabHttpService);
  private readonly name = inject(ActivatedRoute).snapshot.paramMap.get('name') ?? '';

  readonly pageSize = PAGE;
  readonly formats = [
    { value: 'csv', label: 'CSV', hint: 'Every row, as plain data' },
    { value: 'xlsx', label: 'Excel', hint: 'Every row, with headings and the total line' },
    { value: 'pdf', label: 'PDF', hint: 'Up to 5,000 rows to print, with the filters used and the total line' }
  ];
  readonly title = signal('');
  readonly description = signal('');
  readonly filters = signal<ReportFilterField[]>([]);
  readonly values = signal<Record<string, unknown>>({});
  readonly linkOptions = signal<Record<string, Array<{ id: string; title: string }>>>({});
  private readonly linkTitles = signal<Record<string, string>>({});
  readonly page = signal<ReportPage | null>(null);
  /** Kept from the first page: later pages don't recount. */
  readonly total = signal<number | null>(null);
  readonly totals = signal<Record<string, unknown> | null>(null);
  private readonly labels = signal<Record<string, string>>({});
  /** The filters the rows on screen came from; exports and paging use these, not what is typed since. */
  private readonly lastRun = signal<Record<string, unknown> | null>(null);
  readonly stale = computed(() => this.lastRun() !== null && JSON.stringify(this.sent()) !== JSON.stringify(this.lastRun()));
  readonly exporting = signal(false);
  readonly exportJob = signal('');
  readonly openLink = signal('');
  private linkTimer: ReturnType<typeof setTimeout> | undefined;
  readonly offset = signal(0);
  readonly busy = signal(false);
  readonly message = signal('');
  readonly failed = signal(false);
  readonly formLink = computed(() => ['/desk/app/Report', this.name]);
  private readonly numericColumns = computed(() => {
    const rows = this.page()?.rows ?? [];
    return new Set((this.page()?.columns ?? []).filter(column => rows.some(row => typeof row[column] === 'number')));
  });

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      const about = await firstValueFrom(this.http.get<ReportSummary>(`/api/reports/${encodeURIComponent(this.name)}`));
      const filters = about?.filters ?? [];
      this.title.set(String(about?.title ?? ''));
      this.description.set(String(about?.description ?? ''));
      this.filters.set(filters);
      const initial: Record<string, unknown> = {};
      for (const filter of filters) if (filter.default !== undefined && filter.default !== null) initial[filter.fieldname] = filter.default;
      this.values.set(initial);
      if (!filters.some(filter => filter.required && initial[filter.fieldname] === undefined)) await this.run(0);
    } catch (error) {
      this.fail(error);
    }
  }

  /** Runs the report with the filters as typed now, from the first page. */
  async run(_offset = 0): Promise<void> {
    const missing = this.filters().find(filter => filter.required && empty(this.values()[filter.fieldname]));
    if (missing) {
      this.failed.set(true);
      this.message.set(`${missing.label || missing.fieldname} is required.`);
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
    this.exportJob.set('');
    try {
      const result = await firstValueFrom(this.http.post<ReportPage>(`/api/reports/${encodeURIComponent(this.name)}/rows`,
        { filters, offset, limit: PAGE }));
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

  async export(format: string): Promise<void> {
    if (this.exporting()) return;
    this.exporting.set(true);
    try {
      const filters = this.lastRun() ?? this.sent();
      const started = await firstValueFrom(this.http.post<{ job?: string }>(`/api/reports/${encodeURIComponent(this.name)}/export`, { filters, format }));
      this.failed.set(false);
      this.exportJob.set(started?.job ?? '');
      this.message.set(this.stale()
        ? 'Export started with the filters of the last run. You will get a notification with the file when it is ready.'
        : 'Export started. You will get a notification with the file when it is ready.');
    } catch (error) {
      this.fail(error);
    } finally {
      this.exporting.set(false);
    }
  }

  set(fieldname: string, value: unknown): void {
    this.values.update(values => ({ ...values, [fieldname]: value }));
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
    this.linkTimer = setTimeout(() => {
      this.api.getLookupOptions(`${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(filter.options!)}/options`, text, 20).subscribe({
        next: response => this.linkOptions.update(options => ({
          ...options,
          [filter.fieldname]: (response.items ?? []).map(item => ({ id: String(item['id'] ?? ''), title: String(item['title'] ?? item['id'] ?? '') }))
            .filter(option => option.id)
        }))
      });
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

  heading(column: string): string {
    return this.labels()[column] ?? column.replace(/[._]+/g, ' ').replace(/^./, first => first.toUpperCase());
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
