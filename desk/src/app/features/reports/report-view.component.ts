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
  total?: number;
  totals?: Record<string, unknown>;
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
          <button type="button" class="bb-btn" [disabled]="busy()" (click)="export(format.value)" [title]="'Export every row as ' + format.label">{{ format.label }}</button>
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
                <input type="checkbox" class="h-4 w-4" [checked]="!!values()[filter.fieldname]" (change)="set(filter.fieldname, $any($event.target).checked ? 1 : '')">
              }
              @case ('Select') {
                <select class="bb-select h-8 w-44" [value]="text(filter.fieldname)" (change)="set(filter.fieldname, $any($event.target).value)">
                  <option value="">Any</option>
                  @for (choice of choices(filter); track choice) { <option [value]="choice">{{ choice }}</option> }
                </select>
              }
              @case ('Link') {
                <input class="bb-input h-8 w-52" [attr.list]="'report-link-' + filter.fieldname" [value]="linkTitle(filter.fieldname)"
                  [placeholder]="'Search ' + (filter.options || '')" (input)="searchLink(filter, $any($event.target).value)"
                  (change)="pickLink(filter, $any($event.target).value)">
                <datalist [id]="'report-link-' + filter.fieldname">
                  @for (option of linkOptions()[filter.fieldname] ?? []; track option.id) { <option [value]="option.title"></option> }
                </datalist>
              }
              @default {
                <input class="bb-input h-8 w-44" [type]="inputType(filter.fieldtype)" [value]="text(filter.fieldname)"
                  (input)="set(filter.fieldname, $any($event.target).value)">
              }
            }
          </label>
        }
        <button type="submit" class="bb-btn bb-btn-primary" [disabled]="busy()">Run</button>
      </form>
    }
    @if (message()) { <p class="border-b border-border px-4 py-2 text-sm" [class.text-destructive]="failed()" role="status">{{ message() }}</p> }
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
            @if (result.totals) {
              <tfoot>
                <tr class="font-medium">
                  @for (column of result.columns; track column; let first = $first) {
                    <td class="border-t-2 border-border px-3 py-2" [class.text-right]="isNumber(result.totals[column])">
                      {{ result.totals[column] !== undefined ? show(result.totals[column]) : (first ? 'Total, all rows' : '') }}</td>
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
    @if (page()?.total !== undefined && page()!.total! > 0) {
      <footer class="flex items-center gap-3 border-t border-border px-4 py-2 text-xs text-muted-foreground">
        <span>{{ offset() + 1 }}–{{ offset() + (page()?.rows?.length ?? 0) }} of {{ page()!.total }}</span>
        <span class="ml-auto flex gap-2">
          <button type="button" class="bb-btn" [disabled]="busy() || offset() === 0" (click)="run(offset() - pageSize)">Previous</button>
          <button type="button" class="bb-btn" [disabled]="busy() || offset() + pageSize >= page()!.total!" (click)="run(offset() + pageSize)">Next</button>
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
  readonly formats = [{ value: 'csv', label: 'CSV' }, { value: 'xlsx', label: 'Excel' }, { value: 'pdf', label: 'PDF' }];
  readonly title = signal('');
  readonly description = signal('');
  readonly filters = signal<ReportFilterField[]>([]);
  readonly values = signal<Record<string, unknown>>({});
  readonly linkOptions = signal<Record<string, Array<{ id: string; title: string }>>>({});
  private readonly linkTitles = signal<Record<string, string>>({});
  readonly page = signal<ReportPage | null>(null);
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
      const [about, filters] = await Promise.all([
        firstValueFrom(this.http.get<unknown>('/api/document/Report', {
          params: { filters: JSON.stringify([['name', '=', this.name]]), fields: 'title,description', limit: 1 }
        })),
        firstValueFrom(this.http.get<ReportFilterField[]>(`/api/reports/${encodeURIComponent(this.name)}/filters`))
      ]);
      const record = rowsOf(about)[0] ?? {};
      this.title.set(String(record['title'] ?? ''));
      this.description.set(String(record['description'] ?? ''));
      this.filters.set(filters ?? []);
      const initial: Record<string, unknown> = {};
      for (const filter of filters ?? []) if (filter.default !== undefined && filter.default !== null) initial[filter.fieldname] = filter.default;
      this.values.set(initial);
      if (!(filters ?? []).some(filter => filter.required && initial[filter.fieldname] === undefined)) await this.run(0);
    } catch (error) {
      this.fail(error);
    }
  }

  async run(offset: number): Promise<void> {
    const missing = this.filters().find(filter => filter.required && empty(this.values()[filter.fieldname]));
    if (missing) {
      this.failed.set(true);
      this.message.set(`${missing.label || missing.fieldname} is required.`);
      return;
    }
    this.busy.set(true);
    this.message.set('');
    try {
      const result = await firstValueFrom(this.http.post<ReportPage>(`/api/reports/${encodeURIComponent(this.name)}/rows`,
        { filters: this.filled(), offset: Math.max(0, offset), limit: PAGE }));
      this.offset.set(Math.max(0, offset));
      this.page.set(result);
    } catch (error) {
      this.fail(error);
    } finally {
      this.busy.set(false);
    }
  }

  async export(format: string): Promise<void> {
    this.busy.set(true);
    try {
      await firstValueFrom(this.http.post(`/api/reports/${encodeURIComponent(this.name)}/export`, { filters: this.filled(), format }));
      this.failed.set(false);
      this.message.set('Export started. You will get a notification with the file when it is ready.');
    } catch (error) {
      this.fail(error);
    } finally {
      this.busy.set(false);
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
    if (!text) {
      this.set(filter.fieldname, '');
      this.linkTitles.update(titles => ({ ...titles, [filter.fieldname]: '' }));
    }
    this.api.getLookupOptions(`${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(filter.options)}/options`, text, 20).subscribe({
      next: response => this.linkOptions.update(options => ({
        ...options,
        [filter.fieldname]: (response.items ?? []).map(item => ({ id: String(item['id'] ?? ''), title: String(item['title'] ?? item['id'] ?? '') }))
          .filter(option => option.id)
      }))
    });
  }

  pickLink(filter: ReportFilterField, title: string): void {
    const option = (this.linkOptions()[filter.fieldname] ?? []).find(candidate => candidate.title === title);
    this.set(filter.fieldname, option ? option.id : '');
    this.linkTitles.update(titles => ({ ...titles, [filter.fieldname]: option ? option.title : '' }));
  }

  numeric(column: string): boolean {
    return this.numericColumns().has(column);
  }

  isNumber(value: unknown): boolean {
    return typeof value === 'number';
  }

  heading(column: string): string {
    return column.replace(/[._]+/g, ' ').replace(/^./, first => first.toUpperCase());
  }

  show(value: unknown): string {
    if (value === null || value === undefined) return '';
    if (typeof value === 'number') return Number.isInteger(value) ? value.toLocaleString() : value.toLocaleString(undefined, { maximumFractionDigits: 2 });
    if (typeof value === 'boolean') return value ? 'Yes' : 'No';
    return String(value);
  }

  private filled(): Record<string, unknown> {
    return Object.fromEntries(Object.entries(this.values()).filter(([, value]) => !empty(value)));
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

function rowsOf(response: unknown): Array<Record<string, unknown>> {
  if (Array.isArray(response)) return response as Array<Record<string, unknown>>;
  const body = response as { items?: unknown; data?: unknown } | null;
  return (Array.isArray(body?.items) ? body?.items : Array.isArray(body?.data) ? body?.data : []) as Array<Record<string, unknown>>;
}
