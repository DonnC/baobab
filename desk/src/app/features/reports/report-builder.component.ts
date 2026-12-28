import { HttpClient } from '@angular/common/http';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { BbIcon } from '@baobab/ui-angular';
import { firstValueFrom } from 'rxjs';

import { ResizablePanelDirective } from '../../shared/ui/resizable/resizable-panel.directive';
import { BaobabLinkDataSourceService } from '../document-view/baobab-link-data-source.service';

/** A field the current user may report on, as GET /api/reports/fields/{type} gives it. */
interface Field {
  fieldname: string;
  label: string;
  fieldtype: string;
  options?: string | null;
}

type Aggregate = '' | 'sum' | 'count' | 'avg' | 'min' | 'max';

/** A column of the report: a field (or a linked record's field), its heading, and a total if it has one. */
interface Column {
  expression: string;
  label: string;
  aggregate: Aggregate;
  fieldtype: string;
}

/** A condition every row must meet, fixed in the report. */
interface Condition {
  field: string;
  op: string;
  value: string;
}

/** A filter people fill in when they open the report. */
interface Ask {
  field: string;
  label: string;
  operator: string;
  fieldtype: string;
  options: string;
  required: boolean;
  default: string;
}

const OPERATORS = [
  { value: '=', label: 'is' }, { value: '!=', label: 'is not' }, { value: '>', label: 'after / more than' },
  { value: '>=', label: 'on or after / at least' }, { value: '<', label: 'before / less than' },
  { value: '<=', label: 'on or before / at most' }, { value: 'like', label: 'contains' }, { value: 'in', label: 'is one of' },
  { value: 'is', label: 'is set / not set' }, { value: 'empty or >=', label: 'empty, or on or after' }
];

const TOTALS: Array<{ value: Aggregate; label: string; numeric: boolean }> = [
  { value: '', label: 'No total', numeric: false }, { value: 'sum', label: 'Sum', numeric: true },
  { value: 'avg', label: 'Average', numeric: true }, { value: 'min', label: 'Lowest', numeric: false },
  { value: 'max', label: 'Highest', numeric: false }, { value: 'count', label: 'Count', numeric: false }
];

const NUMERIC = ['Int', 'Float', 'Currency'];
const PREVIEW_ROWS = 20;

/**
 * Builds a Query report by choosing, not typing: the document, its fields (and a linked record's fields) as columns,
 * totals, the order, conditions every row meets, and filters people fill in. It writes the same Report record the
 * form does (its Columns JSON and Filters), so the form, the builder and the assistant all edit one definition.
 * Rows are grouped automatically by the columns without a total when any column has one.
 */
@Component({
  selector: 'bb-report-builder',
  imports: [BbIcon, RouterLink, ResizablePanelDirective],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex min-h-0 flex-1 flex-col overflow-hidden bg-background' },
  template: `
    <header class="flex shrink-0 items-center gap-3 border-b border-border bg-card px-4 py-2">
      <a [routerLink]="back()" class="text-muted-foreground hover:text-foreground" title="Back" aria-label="Back"><bb-icon name="chevron-left" [size]="16"></bb-icon></a>
      <input class="bb-input h-8 w-72 text-sm font-semibold" aria-label="Report title" placeholder="Report title" [value]="title()"
        (input)="title.set($any($event.target).value); touch()">
      <span class="ml-auto flex items-center gap-2">
        @if (dirty()) { <span class="text-xs text-muted-foreground">Not saved</span> }
        <button type="button" class="bb-btn px-2" [class.bg-accent]="showPreview()" [attr.aria-pressed]="showPreview()"
          [title]="showPreview() ? 'Hide the preview' : 'Show the preview'" [attr.aria-label]="showPreview() ? 'Hide the preview' : 'Show the preview'"
          (click)="showPreview.set(!showPreview())"><bb-icon name="panel-right" [size]="16"></bb-icon></button>
        @if (saved()) { <a class="bb-btn" [routerLink]="['/desk/reports', saved()]">Open report</a> }
        <button type="button" class="bb-btn bb-btn-primary" [disabled]="busy() || !dirty() || !documentType() || !columns().length" (click)="save()">Save</button>
      </span>
    </header>
    @if (error()) { <p class="shrink-0 border-b border-border bg-destructive/5 px-4 py-2 text-xs text-destructive" role="alert">{{ error() }}</p> }
    @if (notQuery()) {
      <div class="p-8 text-sm">This is {{ notQuery() === 'SQL' ? 'an SQL' : 'an app' }} report. The builder makes Query reports; change this one on <a class="text-brand underline" [routerLink]="back()">its form</a>.</div>
    } @else {
    <div class="flex min-h-0 flex-1">
      <aside bbResizablePanel="report-builder-fields" class="relative flex w-72 min-w-[220px] flex-col border-r border-border bg-card" aria-label="Fields">
        <div class="space-y-2 border-b border-border p-3">
          <label class="block text-xs">
            <span class="text-muted-foreground">Report on</span>
            <select class="bb-select mt-1 h-8 w-full" [value]="documentType()" (change)="chooseDocument($any($event.target).value)">
              <option value="">Choose a document…</option>
              @for (type of documents(); track type.name) { <option [value]="type.name">{{ type.label }}</option> }
            </select>
          </label>
          @if (documentType()) {
            <input class="bb-input h-8 w-full" placeholder="Find a field" aria-label="Find a field" [value]="find()" (input)="find.set($any($event.target).value)">
          }
        </div>
        <div class="min-h-0 flex-1 overflow-y-auto py-1 text-xs">
          @for (field of shownFields(); track field.fieldname) {
            <div class="group flex items-center gap-1 px-2 py-1 hover:bg-accent">
              @if (field.fieldtype === 'Link' && field.options) {
                <button type="button" class="flex h-5 w-5 items-center justify-center text-muted-foreground" (click)="expand(field)"
                  [title]="'Fields of ' + field.label" [attr.aria-label]="'Fields of ' + field.label" [attr.aria-expanded]="!!expanded()[field.fieldname]">
                  <bb-icon [name]="expanded()[field.fieldname] ? 'chevron-down' : 'chevron-right'" [size]="12"></bb-icon>
                </button>
              } @else { <span class="w-5"></span> }
              <button type="button" class="min-w-0 flex-1 truncate text-left text-foreground" (click)="addColumn(field.fieldname, field)" [title]="'Add ' + field.label + ' as a column'">
                {{ field.label }} <span class="text-[10px] text-muted-foreground">{{ field.fieldtype }}</span>
              </button>
              <button type="button" class="hidden h-5 w-5 items-center justify-center text-muted-foreground hover:text-foreground group-hover:flex" (click)="addAsk(field.fieldname, field)"
                title="Let people filter by it" aria-label="Let people filter by it"><bb-icon name="filter" [size]="12"></bb-icon></button>
            </div>
            @if (expanded()[field.fieldname]; as linked) {
              @for (sub of linked; track sub.fieldname) {
                <div class="group flex items-center gap-1 py-1 pl-8 pr-2 hover:bg-accent">
                  <button type="button" class="min-w-0 flex-1 truncate text-left text-foreground" (click)="addColumn(field.fieldname + '.' + sub.fieldname, sub, field.label)"
                    [title]="'Add ' + field.label + ' › ' + sub.label + ' as a column'">
                    {{ sub.label }} <span class="text-[10px] text-muted-foreground">{{ sub.fieldtype }}</span>
                  </button>
                  <button type="button" class="hidden h-5 w-5 items-center justify-center text-muted-foreground hover:text-foreground group-hover:flex"
                    (click)="addAsk(field.fieldname + '.' + sub.fieldname, sub, field.label)" title="Let people filter by it" aria-label="Let people filter by it">
                    <bb-icon name="filter" [size]="12"></bb-icon></button>
                </div>
              }
            }
          } @empty {
            @if (documentType()) { <p class="px-3 py-4 text-muted-foreground">No fields match.</p> }
            @else { <p class="px-3 py-4 text-muted-foreground">Choose what the report reads. Then click a field to add it as a column.</p> }
          }
        </div>
      </aside>

      <section class="min-w-0 flex-1 space-y-6 overflow-y-auto p-6" aria-label="Report">
        <div>
          <h2 class="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Columns</h2>
          <p class="mt-0.5 text-xs text-muted-foreground">Click fields on the left to add them. A column with a total turns the report into a summary: one row for each different value of the other columns.</p>
          <div class="mt-2 divide-y divide-border rounded-md border border-border bg-card">
            @for (column of columns(); track $index; let i = $index; let first = $first; let last = $last) {
              <div class="flex items-center gap-2 px-3 py-2 text-xs">
                <span class="flex flex-col">
                  <button type="button" class="text-muted-foreground hover:text-foreground disabled:opacity-30" [disabled]="first" (click)="move(i, -1)" title="Move up" aria-label="Move up"><bb-icon name="chevron-up" [size]="12"></bb-icon></button>
                  <button type="button" class="text-muted-foreground hover:text-foreground disabled:opacity-30" [disabled]="last" (click)="move(i, 1)" title="Move down" aria-label="Move down"><bb-icon name="chevron-down" [size]="12"></bb-icon></button>
                </span>
                <input class="bb-input h-8 w-48" [value]="column.label" aria-label="Heading" (input)="editColumn(i, { label: $any($event.target).value }, false)">
                @if (column.fieldtype === 'Formula') {
                  <input class="bb-input h-8 min-w-0 flex-1 font-mono text-[11px]" [value]="column.expression" aria-label="Formula"
                    placeholder="total - coalesce(discount, 0)" (change)="editColumn(i, { expression: $any($event.target).value.trim() })">
                } @else {
                  <span class="min-w-0 flex-1 truncate font-mono text-[11px] text-muted-foreground">{{ column.aggregate === 'count' && !column.expression ? 'number of records' : column.expression }}</span>
                }
                <select class="bb-select h-8 w-32" aria-label="Total" [value]="column.aggregate" (change)="editColumn(i, { aggregate: $any($event.target).value })">
                  @for (total of totalsFor(column); track total.value) { <option [value]="total.value">{{ total.label }}</option> }
                </select>
                <button type="button" class="text-muted-foreground hover:text-destructive" (click)="removeColumn(i)" title="Remove" aria-label="Remove"><bb-icon name="trash" [size]="14"></bb-icon></button>
              </div>
            } @empty {
              <p class="px-3 py-4 text-xs text-muted-foreground">No columns yet.</p>
            }
          </div>
          @if (documentType()) {
            <div class="mt-2 flex gap-4">
              <button type="button" class="text-xs font-medium text-brand hover:underline" (click)="addCount()">+ Number of records</button>
              <button type="button" class="text-xs font-medium text-brand hover:underline" (click)="addFormula()">+ Formula</button>
            </div>
            @if (hasFormula()) {
              <p class="mt-2 text-[11px] text-muted-foreground">A formula uses fields by name, a linked record's with a dot (<code>customer.region</code>), <code>+ - * /</code>, comparisons, <code>and</code>, <code>or</code>, and <code>if</code>, <code>coalesce</code>, <code>round</code>, <code>abs</code>, <code>concat</code>, <code>lower</code>, <code>upper</code>, <code>year</code>, <code>month</code>, <code>day</code>. The preview shows a mistake.</p>
            }
          }
          @if (groupBy().length) {
            <p class="mt-2 text-xs text-muted-foreground">One row for each {{ groupNames() }}.</p>
          }
        </div>

        <div>
          <h2 class="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Order</h2>
          <div class="mt-2 flex items-center gap-2 text-xs">
            <select class="bb-select h-8 w-56" aria-label="Order by" [value]="orderColumn()" (change)="orderColumn.set($any($event.target).value); touch()">
              <option value="">Newest first (default)</option>
              @for (column of columns(); track $index) { <option [value]="key(column)">{{ column.label }}</option> }
            </select>
            @if (orderColumn()) {
              <select class="bb-select h-8 w-40" aria-label="Direction" [value]="descending() ? 'desc' : 'asc'" (change)="descending.set($any($event.target).value === 'desc'); touch()">
                <option value="asc">Lowest / A first</option><option value="desc">Highest / Z first</option>
              </select>
            }
          </div>
        </div>

        <div>
          <h2 class="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Only rows where</h2>
          <p class="mt-0.5 text-xs text-muted-foreground">Conditions every row meets, always. People opening the report can't change them.</p>
          <div class="mt-2 space-y-2">
            @for (condition of conditions(); track $index; let i = $index) {
              <div class="flex items-center gap-2 text-xs">
                <select class="bb-select h-8 w-48" aria-label="Field" [value]="condition.field" (change)="editCondition(i, { field: $any($event.target).value })">
                  @for (field of fields(); track field.fieldname) { <option [value]="field.fieldname">{{ field.label }}</option> }
                </select>
                <select class="bb-select h-8 w-44" aria-label="Operator" [value]="condition.op" (change)="editCondition(i, { op: $any($event.target).value })">
                  @for (op of operators; track op.value) { <option [value]="op.value">{{ op.label }}</option> }
                </select>
                @if (condition.op === 'is') {
                  <select class="bb-select h-8 w-40" aria-label="Value" [value]="condition.value" (change)="editCondition(i, { value: $any($event.target).value })">
                    <option value="set">set</option><option value="not set">not set</option>
                  </select>
                } @else if (fieldOf(condition.field)?.fieldtype === 'Select') {
                  <select class="bb-select h-8 w-40" aria-label="Value" [value]="condition.value" (change)="editCondition(i, { value: $any($event.target).value })">
                    <option value=""></option>
                    @for (choice of choices(fieldOf(condition.field)?.options); track choice) { <option [value]="choice">{{ choice }}</option> }
                  </select>
                } @else if (fieldOf(condition.field)?.fieldtype === 'Check') {
                  <select class="bb-select h-8 w-40" aria-label="Value" [value]="condition.value" (change)="editCondition(i, { value: $any($event.target).value })">
                    <option value="1">Yes</option><option value="0">No</option>
                  </select>
                } @else if (fieldOf(condition.field)?.fieldtype === 'Link' && fieldOf(condition.field)?.options) {
                  <span class="relative">
                    <input class="bb-input h-8 w-48" aria-label="Value" autocomplete="off" [value]="conditionTitle(i)"
                      [placeholder]="'Search ' + fieldOf(condition.field)?.options" (input)="searchCondition(i, $any($event.target).value)"
                      (focus)="searchCondition(i, conditionTitle(i))" (blur)="closeCondition(i)">
                    @if (openCondition() === i && conditionOptions().length) {
                      <ul class="absolute z-30 mt-1 max-h-60 w-64 overflow-auto rounded-md border border-border bg-card py-1 shadow-md" role="listbox">
                        @for (option of conditionOptions(); track option.id) {
                          <li role="option" class="cursor-pointer px-3 py-1.5 hover:bg-accent" (mousedown)="$event.preventDefault(); pickCondition(i, option)">
                            <span class="block truncate">{{ option.title }}</span>
                            @if (option.name && option.title !== option.name) { <span class="block truncate text-[11px] text-muted-foreground">{{ option.name }}</span> }
                          </li>
                        }
                      </ul>
                    }
                  </span>
                } @else {
                  <input class="bb-input h-8 w-40" aria-label="Value" [type]="inputType(fieldOf(condition.field)?.fieldtype)" [value]="condition.value"
                    (change)="editCondition(i, { value: $any($event.target).value })">
                }
                <button type="button" class="text-muted-foreground hover:text-destructive" (click)="removeCondition(i)" title="Remove" aria-label="Remove"><bb-icon name="trash" [size]="14"></bb-icon></button>
              </div>
            }
            @if (documentType()) {
              <button type="button" class="text-xs font-medium text-brand hover:underline" (click)="addCondition()">+ Condition</button>
            }
          </div>
        </div>

        <div>
          <h2 class="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Filters people fill in</h2>
          <p class="mt-0.5 text-xs text-muted-foreground">Asked when the report opens. Add one with the filter icon next to a field. A default such as &#64;today-30 or &#64;me fills it in.</p>
          <div class="mt-2 space-y-2">
            @for (ask of asks(); track $index; let i = $index) {
              <div class="flex flex-wrap items-center gap-2 rounded-md border border-border bg-card px-3 py-2 text-xs">
                <input class="bb-input h-8 w-40" aria-label="Label" [value]="ask.label" (input)="editAsk(i, { label: $any($event.target).value })">
                <span class="font-mono text-[11px] text-muted-foreground">{{ ask.field }}</span>
                <select class="bb-select h-8 w-44" aria-label="Operator" [value]="ask.operator" (change)="editAsk(i, { operator: $any($event.target).value })">
                  @for (op of operators; track op.value) { @if (op.value !== 'is') { <option [value]="op.value">{{ op.label }}</option> } }
                </select>
                <input class="bb-input h-8 w-32" aria-label="Default" placeholder="Default" [value]="ask.default" (input)="editAsk(i, { default: $any($event.target).value })">
                <label class="flex items-center gap-1"><input type="checkbox" [checked]="ask.required" (change)="editAsk(i, { required: $any($event.target).checked })"> Required</label>
                <button type="button" class="ml-auto text-muted-foreground hover:text-destructive" (click)="removeAsk(i)" title="Remove" aria-label="Remove"><bb-icon name="trash" [size]="14"></bb-icon></button>
              </div>
            } @empty {
              <p class="text-xs text-muted-foreground">None: the report shows every row that meets the conditions.</p>
            }
          </div>
        </div>
      </section>

      @if (showPreview()) {
        <aside bbResizablePanel="report-builder-preview" class="relative flex w-[40%] min-w-[300px] flex-col border-l border-border bg-card" aria-label="Preview">
          <div class="flex items-center gap-2 border-b border-border px-3 py-2">
            <span class="text-xs font-medium text-muted-foreground">Preview, first {{ previewRows }} rows</span>
            @if (previewing()) { <span class="text-xs text-muted-foreground">Running…</span> }
            <button type="button" class="ml-auto text-muted-foreground hover:text-foreground" (click)="preview()" title="Run the preview again" aria-label="Run the preview again"><bb-icon name="refresh-cw" [size]="14"></bb-icon></button>
          </div>
          <div class="min-h-0 flex-1 overflow-auto">
            @if (previewError()) {
              <p class="p-3 text-xs text-destructive">{{ previewError() }}</p>
            } @else if (rows().length) {
              <table class="min-w-full text-xs">
                <thead class="sticky top-0 bg-card"><tr class="border-b border-border">
                  @for (column of columns(); track $index) {
                    <th class="whitespace-nowrap px-3 py-2 text-left text-[11px] font-semibold uppercase tracking-wide text-muted-foreground">{{ column.label }}</th>
                  }
                </tr></thead>
                <tbody class="divide-y divide-border">
                  @for (row of rows(); track $index) {
                    <tr>@for (column of columns(); track $index) {
                      <td class="px-3 py-2" [class.text-right]="isNumber(row[savedName(column)])">{{ show(row[savedName(column)]) }}</td>
                    }</tr>
                  }
                </tbody>
              </table>
            } @else {
              <p class="p-3 text-xs text-muted-foreground">{{ columns().length ? 'No rows match.' : 'Add columns to see rows.' }}</p>
            }
            @if (asks().length) { <p class="border-t border-border p-3 text-[11px] text-muted-foreground">The preview leaves out the filters people fill in.</p> }
          </div>
        </aside>
      }
    </div>
    }
  `
})
export class ReportBuilderComponent {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly routeName = inject(ActivatedRoute).snapshot.paramMap.get('name') ?? 'new';

  readonly operators = OPERATORS;
  readonly previewRows = PREVIEW_ROWS;
  readonly saved = signal(this.routeName === 'new' ? '' : this.routeName);
  readonly title = signal('');
  readonly documentType = signal('');
  readonly documents = signal<Array<{ name: string; label: string }>>([]);
  readonly fields = signal<Field[]>([]);
  readonly expanded = signal<Record<string, Field[]>>({});
  readonly find = signal('');
  readonly columns = signal<Column[]>([]);
  readonly orderColumn = signal('');
  readonly descending = signal(false);
  readonly conditions = signal<Condition[]>([]);
  readonly asks = signal<Ask[]>([]);
  readonly rows = signal<Array<Record<string, unknown>>>([]);
  readonly dirty = signal(false);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly notQuery = signal('');
  readonly previewing = signal(false);
  readonly previewError = signal('');
  readonly showPreview = signal(localStorage.getItem('bb.report-builder.preview') !== 'off');
  readonly back = computed(() => this.saved() ? ['/desk/app/Report', this.saved()] : ['/desk/app/Report']);
  readonly shownFields = computed(() => {
    const text = this.find().trim().toLowerCase();
    return text ? this.fields().filter(field => field.label.toLowerCase().includes(text) || field.fieldname.includes(text)) : this.fields();
  });
  /** Grouped by every column without a total, once any column has one. */
  readonly groupBy = computed(() => this.columns().some(column => column.aggregate)
    ? this.columns().filter(column => !column.aggregate).map(column => column.expression) : []);
  readonly groupNames = computed(() => {
    const names = this.columns().filter(column => !column.aggregate).map(column => column.label.toLowerCase());
    return names.length ? names.join(' and ') : 'report (one row of totals)';
  });
  /** What the preview depends on; headings are left out so typing one doesn't rerun it. */
  private readonly previewSpec = computed(() => JSON.stringify({
    type: this.documentType(), columns: this.columns().map(column => [column.expression, column.aggregate, column.aggregate ? column.label : '']),
    order: [this.orderColumn(), this.descending()], conditions: this.conditions()
  }));
  private previewTimer: ReturnType<typeof setTimeout> | undefined;

  constructor() {
    void this.load();
    effect(() => {
      this.previewSpec();
      if (!this.showPreview()) return;
      localStorage.setItem('bb.report-builder.preview', 'on');
      untracked(() => {
        clearTimeout(this.previewTimer);
        this.previewTimer = setTimeout(() => void this.preview(), 700);
      });
    });
    effect(() => { if (!this.showPreview()) localStorage.setItem('bb.report-builder.preview', 'off'); });
  }

  private async load(): Promise<void> {
    try {
      const types = await firstValueFrom(this.http.get<Array<Record<string, unknown>>>('/api/core/document'));
      this.documents.set((types ?? []).filter(type => !type['child'])
        .map(type => ({ name: String(type['resource_name']), label: String(type['resource_label'] || type['resource_name']) }))
        .sort((a, b) => a.label.localeCompare(b.label)));
      if (!this.saved()) return;
      const report = await firstValueFrom(this.http.get<Record<string, unknown>>(`/api/document/Report/${encodeURIComponent(this.saved())}`));
      this.title.set(String(report['title'] ?? ''));
      const source = String(report['source'] ?? 'Query') || 'Query';
      if (source !== 'Query') { this.notQuery.set(source); return; }
      const type = String(report['document_type'] ?? '');
      if (type) await this.useDocument(type);
      this.read(parse(report['query']), parse(report['filters']));
      this.dirty.set(false);
    } catch (error) {
      this.fail(error, 'The report could not be opened.');
    }
  }

  /** Fills the builder from a saved Columns JSON and Filters list. */
  private read(query: any, filters: any): void {
    const byName = new Map(this.fields().map(field => [field.fieldname, field]));
    this.columns.set((query?.columns ?? []).map((column: any) => {
      const expression = String(column.expression ?? '');
      const field = byName.get(expression);
      return {
        expression, aggregate: (String(column.aggregate ?? '').toLowerCase() as Aggregate),
        label: column.as && column.as !== expression ? humanize(String(column.as)) : field?.label ?? humanize(expression || 'count'),
        // Neither a field nor a linked record's field (customer.region): a formula, shown so it can be changed.
        fieldtype: field?.fieldtype ?? (expression && !/^[a-z_][a-z0-9_]*(\.[a-z_][a-z0-9_]*){0,3}$/i.test(expression) ? 'Formula'
          : column.aggregate ? 'Float' : 'Data')
      };
    }));
    const order = (query?.order_by ?? [])[0];
    const orderKey = order ? String(order.column ?? '') : '';
    const match = this.columns().find(column => column.expression === orderKey || this.key(column) === orderKey || slug(column.label) === orderKey);
    this.orderColumn.set(match ? this.key(match) : '');
    this.descending.set(!!order?.descending);
    this.conditions.set((Array.isArray(query?.filters) ? query.filters : []).filter((row: unknown) => Array.isArray(row))
      .map((row: unknown[]) => ({ field: String(row[0] ?? ''), op: String(row[1] ?? '='), value: row[2] === null || row[2] === undefined ? '' : String(row[2]) })));
    this.asks.set((Array.isArray(filters) ? filters : []).map((filter: any) => ({
      field: String(filter.field || filter.fieldname || ''), label: String(filter.label || humanize(String(filter.fieldname ?? ''))),
      operator: String(filter.operator || '='), fieldtype: String(filter.fieldtype || 'Data'), options: String(filter.options ?? ''),
      required: !!filter.required, default: filter.default === undefined || filter.default === null ? '' : String(filter.default)
    })));
  }

  async chooseDocument(type: string): Promise<void> {
    if (type === this.documentType()) return;
    if (this.columns().length && !confirm('Start again with another document? The columns, conditions and filters are cleared.')) return;
    this.columns.set([]);
    this.conditions.set([]);
    this.asks.set([]);
    this.orderColumn.set('');
    await this.useDocument(type);
    if (!this.title() && type) this.title.set(this.documents().find(doc => doc.name === type)?.label ?? type);
    this.touch();
  }

  private async useDocument(type: string): Promise<void> {
    this.documentType.set(type);
    this.expanded.set({});
    this.fields.set(type ? await this.fieldsOf(type) : []);
  }

  private async fieldsOf(type: string): Promise<Field[]> {
    try {
      return await firstValueFrom(this.http.get<Field[]>(`/api/reports/fields/${encodeURIComponent(type)}`)) ?? [];
    } catch (error) {
      this.fail(error, `The fields of ${type} could not be read.`);
      return [];
    }
  }

  async expand(field: Field): Promise<void> {
    if (this.expanded()[field.fieldname]) {
      this.expanded.update(open => { const next = { ...open }; delete next[field.fieldname]; return next; });
      return;
    }
    // A linked record's own Links aren't offered again: one step keeps reports readable and fast.
    const linked = (await this.fieldsOf(field.options!)).filter(sub => sub.fieldname !== 'name');
    this.expanded.update(open => ({ ...open, [field.fieldname]: linked }));
  }

  addColumn(expression: string, field: Field, parent?: string): void {
    if (this.columns().some(column => column.expression === expression && !column.aggregate)) return;
    this.columns.update(columns => [...columns, { expression, label: parent ? `${parent} ${field.label.toLowerCase()}` : field.label, aggregate: '', fieldtype: field.fieldtype }]);
    this.touch();
  }

  addFormula(): void {
    this.columns.update(columns => [...columns, { expression: '', label: 'Formula', aggregate: '', fieldtype: 'Formula' }]);
    this.dirty.set(true);
  }

  readonly hasFormula = computed(() => this.columns().some(column => column.fieldtype === 'Formula'));

  private readonly links = inject(BaobabLinkDataSourceService);
  readonly openCondition = signal(-1);
  readonly conditionOptions = signal<Array<{ id: string; title: string; name?: string }>>([]);
  /** Titles of picked Link records by condition; the condition itself keeps the id. */
  private readonly conditionTitles = signal<Record<number, string>>({});
  /** What is being typed in a Link condition, until a record is picked. */
  private readonly typing = signal<{ index: number; text: string } | null>(null);
  private conditionTimer: ReturnType<typeof setTimeout> | undefined;

  conditionTitle(index: number): string {
    const typed = this.typing();
    if (typed?.index === index) return typed.text;
    return this.conditionTitles()[index] ?? this.conditions()[index]?.value ?? '';
  }

  searchCondition(index: number, text: string): void {
    const target = this.fieldOf(this.conditions()[index]?.field ?? '')?.options;
    if (!target) return;
    this.openCondition.set(index);
    this.typing.set({ index, text });
    clearTimeout(this.conditionTimer);
    this.conditionTimer = setTimeout(async () => {
      const found = await this.links.findRecords(target, text, 20).catch(() => []);
      this.conditionOptions.set(found.map(record => ({ id: record.id, title: record.title || record.name, name: record.name })));
    }, 200);
  }

  pickCondition(index: number, option: { id: string; title: string }): void {
    this.conditionTitles.update(titles => ({ ...titles, [index]: option.title }));
    this.typing.set(null);
    this.openCondition.set(-1);
    this.editCondition(index, { value: option.id });
  }

  /** Leaving without picking keeps the condition as it was. */
  closeCondition(index: number): void {
    if (this.openCondition() === index) this.openCondition.set(-1);
    if (this.typing()?.index === index) this.typing.set(null);
  }

  addCount(): void {
    if (this.columns().some(column => column.aggregate === 'count' && !column.expression)) return;
    this.columns.update(columns => [...columns, { expression: '', label: 'Records', aggregate: 'count', fieldtype: 'Int' }]);
    this.touch();
  }

  editColumn(index: number, change: Partial<Column>, structural = true): void {
    this.columns.update(columns => columns.map((column, i) => i === index ? { ...column, ...change } : column));
    if (structural) this.touch(); else this.dirty.set(true);
  }

  removeColumn(index: number): void {
    const removed = this.columns()[index];
    this.columns.update(columns => columns.filter((_, i) => i !== index));
    if (removed && this.orderColumn() === this.key(removed)) this.orderColumn.set('');
    this.touch();
  }

  move(index: number, step: number): void {
    this.columns.update(columns => {
      const next = [...columns];
      const [moved] = next.splice(index, 1);
      next.splice(index + step, 0, moved);
      return next;
    });
    this.touch();
  }

  totalsFor(column: Column): typeof TOTALS {
    if (column.fieldtype === 'Formula') return TOTALS;
    if (!column.expression) return TOTALS.filter(total => total.value === 'count');
    return TOTALS.filter(total => !total.numeric || NUMERIC.includes(column.fieldtype));
  }

  addCondition(): void {
    const first = this.fields().find(field => field.fieldname !== 'name') ?? this.fields()[0];
    if (!first) return;
    this.conditions.update(conditions => [...conditions, { field: first.fieldname, op: '=', value: '' }]);
    this.touch();
  }

  editCondition(index: number, change: Partial<Condition>): void {
    if (change.field) this.conditionTitles.update(titles => { const { [index]: _old, ...rest } = titles; return rest; });
    this.conditions.update(conditions => conditions.map((condition, i) => {
      if (i !== index) return condition;
      const next = { ...condition, ...change };
      if (change.op === 'is') next.value = 'set';
      if (change.field && change.field !== condition.field) next.value = '';
      return next;
    }));
    this.touch();
  }

  removeCondition(index: number): void {
    this.conditions.update(conditions => conditions.filter((_, i) => i !== index));
    this.conditionTitles.set({});
    this.touch();
  }

  addAsk(fieldPath: string, field: Field, parent?: string): void {
    if (this.asks().some(ask => ask.field === fieldPath)) return;
    const range = ['Date', 'Datetime'].includes(field.fieldtype);
    this.asks.update(asks => [...asks, {
      field: fieldPath, label: parent ? `${parent} ${field.label.toLowerCase()}` : (range ? `${field.label} from` : field.label),
      operator: range ? '>=' : '=', fieldtype: field.fieldtype, options: field.options ?? '', required: false, default: ''
    }]);
    this.touch();
  }

  editAsk(index: number, change: Partial<Ask>): void {
    this.asks.update(asks => asks.map((ask, i) => i === index ? { ...ask, ...change } : ask));
    this.dirty.set(true);
  }

  removeAsk(index: number): void {
    this.asks.update(asks => asks.filter((_, i) => i !== index));
    this.dirty.set(true);
  }

  touch(): void {
    this.dirty.set(true);
  }

  /** A column's name in the rows: its heading as a name for totals, otherwise the field path. */
  key(column: Column): string {
    return column.aggregate ? slug(column.label) || column.aggregate : column.expression;
  }

  /** The column's name in the saved report's rows: its "as", or its field path. */
  savedName(column: Column): string {
    const index = this.columns().indexOf(column);
    const saved = (this.query()['columns'] as Array<Record<string, unknown>>)[index];
    return String(saved?.['as'] ?? column.expression);
  }

  fieldOf(name: string): Field | undefined {
    return this.fields().find(field => field.fieldname === name);
  }

  choices(options: string | null | undefined): string[] {
    return String(options ?? '').split('\n').map(choice => choice.trim()).filter(Boolean);
  }

  inputType(fieldtype: string | undefined): string {
    return fieldtype === 'Date' ? 'date' : fieldtype === 'Datetime' ? 'datetime-local' : NUMERIC.includes(fieldtype ?? '') ? 'number' : 'text';
  }

  isNumber(value: unknown): boolean {
    return typeof value === 'number';
  }

  show(value: unknown): string {
    if (value === null || value === undefined) return '';
    if (typeof value === 'number') return Number.isInteger(value) ? value.toLocaleString() : value.toLocaleString(undefined, { maximumFractionDigits: 2 });
    if (typeof value === 'boolean') return value ? 'Yes' : 'No';
    return String(value);
  }

  /** The Columns JSON the Report record keeps, the same shape POST /api/query takes. */
  private query(): Record<string, unknown> {
    const columns = this.columns().map(column => {
      const out: Record<string, unknown> = {};
      if (column.expression) out['expression'] = column.expression;
      if (column.aggregate) out['aggregate'] = column.aggregate;
      const name = this.key(column);
      if (column.aggregate || slug(column.label) !== slug(this.fieldOf(column.expression)?.label ?? column.expression)) out['as'] = column.aggregate ? name : slug(column.label);
      return out;
    });
    const spec: Record<string, unknown> = { columns };
    // Grouped by each column without a total, by the name the column has in the report.
    if (this.groupBy().length) {
      spec['group_by'] = this.columns().map((column, index) => column.aggregate ? null : String(columns[index]['as'] ?? column.expression))
        .filter((name): name is string => !!name);
    }
    if (this.orderColumn()) {
      const ordered = this.columns().find(column => this.key(column) === this.orderColumn());
      spec['order_by'] = [{ column: ordered ? (columns[this.columns().indexOf(ordered)]['as'] ?? ordered.expression) : this.orderColumn(), descending: this.descending() }];
    }
    const conditions = this.conditions().filter(condition => condition.field && (condition.value !== '' || condition.op === 'is'))
      .map(condition => [condition.field, condition.op, condition.op === 'in' ? condition.value.split(',').map(part => part.trim()) : condition.value]);
    if (conditions.length) spec['filters'] = conditions;
    return spec;
  }

  private filters(): Array<Record<string, unknown>> {
    const used = new Set<string>();
    return this.asks().map(ask => {
      let fieldname = slug(ask.label) || ask.field.replace(/\./g, '_');
      while (used.has(fieldname)) fieldname += '_2';
      used.add(fieldname);
      const out: Record<string, unknown> = { fieldname, label: ask.label, fieldtype: ask.fieldtype, field: ask.field, operator: ask.operator };
      if (ask.options) out['options'] = ask.options;
      if (ask.required) out['required'] = true;
      if (ask.default) out['default'] = ask.default;
      return out;
    });
  }

  async preview(): Promise<void> {
    if (!this.documentType() || !this.columns().length) { this.rows.set([]); this.previewError.set(''); return; }
    this.previewing.set(true);
    try {
      // The same reading as the saved report: Link titles, totals' names. Rows are keyed as the report names them.
      const answer = await firstValueFrom(this.http.post<{ rows?: Array<Record<string, unknown>> }>('/api/reports/preview',
        { document_type: this.documentType(), query: this.query(), limit: PREVIEW_ROWS },
        // The preview panel shows what went wrong, so no toast as well.
        { context: silentHttpContext() }));
      this.rows.set(answer?.rows ?? []);
      this.previewError.set('');
    } catch (error) {
      this.rows.set([]);
      const body = (error as { error?: { detail?: string } })?.error;
      this.previewError.set(body?.detail ?? 'The preview could not run.');
    } finally {
      this.previewing.set(false);
    }
  }

  async save(): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    const body = {
      title: this.title().trim() || 'Report', source: 'Query', document_type: this.documentType(), enabled: 1,
      query: JSON.stringify(this.query(), null, 2), filters: JSON.stringify(this.filters(), null, 2)
    };
    try {
      if (this.saved()) {
        await firstValueFrom(this.http.put(`/api/document/Report/${encodeURIComponent(this.saved())}`, body));
      } else {
        const created = await firstValueFrom(this.http.post<Record<string, unknown>>('/api/document/Report', body));
        this.saved.set(String(created['name'] ?? ''));
        void this.router.navigate(['/desk/reports', this.saved(), 'builder'], { replaceUrl: true });
      }
      this.dirty.set(false);
    } catch (error) {
      this.fail(error, 'The report could not be saved.');
    } finally {
      this.busy.set(false);
    }
  }

  private fail(error: unknown, fallback: string): void {
    const body = (error as { error?: { detail?: string; message?: string } })?.error;
    this.error.set(body?.detail ?? body?.message ?? fallback);
  }
}

function parse(value: unknown): any {
  if (value === null || value === undefined || value === '') return null;
  if (typeof value !== 'string') return value;
  try { return JSON.parse(value); } catch { return null; }
}

function slug(text: string): string {
  return text.toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^_+|_+$/g, '').slice(0, 60);
}

function humanize(name: string): string {
  return name.replace(/[._]+/g, ' ').replace(/^./, first => first.toUpperCase());
}
