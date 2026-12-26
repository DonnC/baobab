import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { BbDialog, BbIcon, BbOverlay } from '@baobab/ui-angular';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabDocument, BaobabResourceDefinition, BaobabTreeNodeRef } from '../../data-access/models/baobab-api.models';
import { DocumentDraftStateService } from '../document-view/document-draft-state.service';
import { DESK_ROUTE } from '../../utils/constants/routes.const';
import { searchFieldFor } from '../../utils/helpers/list-filter.helper';

/** Records one opened branch loads at a time. */
const PAGE = 50;
/** Expand all stops after this many levels or rows. */
const EXPAND_LEVELS = 3;
const EXPAND_ROWS = 500;

interface TreeRow {
  id: string;
  name: string;
  title: string;
  code: string;
  badge: string;
  values: string[];
  group: boolean;
}

interface Branch {
  rows: TreeRow[];
  more: boolean;
  loading: boolean;
}

/** One visible line of the tree: a record, or the "Load more" line closing a branch. */
interface Line {
  kind: 'row' | 'more';
  row?: TreeRow;
  parent: string;
  depth: number;
}

const ROOT = '';

/**
 * A document type's records as a tree: each branch loads one page when opened, with child counts for the rows shown.
 * Built on the ordinary list API, so filters, permissions and record scopes apply as in the list.
 */
@Component({
  selector: 'app-tree-view',
  imports: [BbIcon, BbDialog],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex min-h-0 flex-1 flex-col overflow-hidden' },
  template: `
    <div class="flex shrink-0 items-center gap-2 border-b border-border bg-card px-8 py-2 text-xs">
      <button type="button" class="bb-btn bb-btn-ghost" (click)="expandAll()" [disabled]="expanding()">
        <bb-icon name="chevron-down" [size]="14" /> Expand all
      </button>
      <button type="button" class="bb-btn bb-btn-ghost" (click)="collapseAll()">
        <bb-icon name="chevron-right" [size]="14" /> Collapse all
      </button>
      @if (notice()) { <span class="text-muted-foreground" role="status">{{ notice() }}</span> }
    </div>

    <div class="min-h-0 flex-1 overflow-auto bg-card">
      <div role="treegrid" [attr.aria-label]="schema().resource_label" [attr.aria-colcount]="1 + valueFields().length"
        class="min-w-full text-xs" (keydown)="onKey($event)">
        @if (valueFields().length) {
          <div role="row" class="sticky top-0 z-10 flex border-b border-border bg-card px-4 py-2 text-[11px] font-semibold uppercase tracking-wide text-muted-foreground">
            <span role="columnheader" class="flex-1">{{ schema().resource_label }}</span>
            @for (field of valueFields(); track field.fieldname) {
              <span role="columnheader" class="w-36 shrink-0 text-right max-md:hidden">{{ field.label }}</span>
            }
            <span class="w-28 shrink-0"></span>
          </div>
        }
        @for (line of lines(); track line.kind + (line.row?.id ?? line.parent)) {
          @if (line.kind === 'row' && line.row; as row) {
            <div role="row" tabindex="-1" [attr.data-tree-id]="row.id" [attr.aria-level]="line.depth + 1"
              [attr.aria-expanded]="hasChildren(row) ? expanded().has(row.id) : null"
              class="group flex items-center border-b border-border/60 px-4 py-1.5 outline-hidden hover:bg-accent/50 focus:bg-accent focus-visible:ring-2 focus-visible:ring-brand/30"
              (focus)="focused.set(row.id)" (dblclick)="open(row)">
              <span role="gridcell" class="flex min-w-0 flex-1 items-center gap-1.5" [style.padding-left.rem]="line.depth * 1.25">
                @if (hasChildren(row)) {
                  <button type="button" tabindex="-1" class="flex h-5 w-5 shrink-0 items-center justify-center rounded text-muted-foreground hover:bg-accent"
                    [attr.aria-label]="(expanded().has(row.id) ? 'Close ' : 'Open ') + row.title" (click)="toggle(row)">
                    <bb-icon [name]="expanded().has(row.id) ? 'chevron-down' : 'chevron-right'" [size]="14" />
                  </button>
                } @else { <span class="w-5 shrink-0"></span> }
                <bb-icon [name]="row.group || hasChildren(row) ? (expanded().has(row.id) ? 'folder-open' : 'folder') : 'file-text'" [size]="15"
                  class="shrink-0" [class.text-brand]="row.group || hasChildren(row)" [class.text-muted-foreground]="!(row.group || hasChildren(row))" />
                <button type="button" tabindex="-1" class="truncate text-left font-medium text-foreground hover:underline" (click)="open(row)">{{ row.title }}</button>
                @if (row.code) { <span class="shrink-0 font-mono text-[11px] text-muted-foreground">{{ row.code }}</span> }
                @if (row.badge) { <span class="shrink-0 rounded-full border border-border bg-muted/60 px-2 py-px text-[10px] text-muted-foreground">{{ row.badge }}</span> }
                @if (counts()[row.id]; as count) { <span class="shrink-0 text-[10px] text-muted-foreground" [title]="(count > 100 ? 'More than 100' : count) + ' directly under it'">{{ count > 100 ? '100+' : count }}</span> }
              </span>
              @for (value of row.values; track $index) {
                <span role="gridcell" class="w-36 shrink-0 truncate text-right tabular-nums text-foreground max-md:hidden">{{ value }}</span>
              }
              <span class="flex w-28 shrink-0 justify-end gap-0.5 opacity-0 group-hover:opacity-100 group-focus:opacity-100 group-focus-within:opacity-100">
                @if (canCreate() && (row.group || !groupField())) {
                  <button type="button" tabindex="-1" class="bb-btn-icon" [title]="'Add under ' + row.title" [attr.aria-label]="'Add under ' + row.title" (click)="addChild(row)"><bb-icon name="plus" [size]="14" /></button>
                }
                @if (canWrite()) {
                  <button type="button" tabindex="-1" class="bb-btn-icon" [title]="'Move ' + row.title" [attr.aria-label]="'Move ' + row.title" (click)="startMove(row)"><bb-icon name="move" [size]="14" /></button>
                }
                @if (canDelete()) {
                  <button type="button" tabindex="-1" class="bb-btn-icon" [title]="'Delete ' + row.title" [attr.aria-label]="'Delete ' + row.title" (click)="remove(row)"><bb-icon name="trash" [size]="14" /></button>
                }
              </span>
            </div>
          } @else {
            <div role="row" class="border-b border-border/60 px-4 py-1.5">
              <button type="button" class="text-[11px] font-medium text-brand hover:underline" [style.margin-left.rem]="line.depth * 1.25 + 1.75"
                [disabled]="branches()[line.parent]?.loading" (click)="loadMore(line.parent)">
                {{ branches()[line.parent]?.loading ? 'Loading…' : 'Load more' }}
              </button>
            </div>
          }
        } @empty {
          @if (branches()[root]?.loading) {
            <p class="px-8 py-10 text-center text-xs text-muted-foreground">Loading…</p>
          } @else {
            <div class="px-8 py-12 text-center">
              <p class="text-sm font-medium text-foreground">No records yet</p>
              @if (canCreate()) { <button type="button" class="bb-btn bb-btn-primary mt-3" (click)="addChild(null)"><bb-icon name="plus" [size]="14" /> Add</button> }
            </div>
          }
        }
      </div>
    </div>

    @if (moving(); as row) {
      <bb-dialog [title]="'Move ' + row.title" size="sm" (closed)="moving.set(null)">
        <label class="block text-xs font-medium text-foreground" for="tree-move-search">Put it under</label>
        <input id="tree-move-search" class="bb-input mt-1" placeholder="Search" [value]="moveQuery()" (input)="searchDestinations($any($event.target).value)">
        <ul class="mt-2 max-h-64 space-y-0.5 overflow-y-auto" role="listbox" aria-label="Destinations">
          <li><button type="button" class="w-full rounded px-2 py-1.5 text-left text-xs hover:bg-accent" (click)="move(row, null)">The top level</button></li>
          @for (choice of destinations(); track choice.id) {
            <li><button type="button" class="w-full rounded px-2 py-1.5 text-left text-xs hover:bg-accent" (click)="move(row, choice)">{{ choice.title }}</button></li>
          }
        </ul>
        @if (moveError()) { <p class="mt-2 text-xs text-destructive" role="alert">{{ moveError() }}</p> }
      </bb-dialog>
    }
  `
})
export class TreeViewComponent {
  private readonly http = inject(BaobabHttpService);
  private readonly router = inject(Router);
  private readonly overlay = inject(BbOverlay);
  private readonly drafts = inject(DocumentDraftStateService);
  private readonly host = inject(ElementRef<HTMLElement>);

  readonly documentType = input.required<string>();
  readonly schema = input.required<BaobabResourceDefinition>();
  /** The list's own filters, as [field, operator, value] triples; they apply to every branch. */
  readonly filters = input<Array<[string, string, string | string[]]>>([]);
  readonly documentRoute = input.required<string>();
  readonly canCreate = input(false);
  readonly canWrite = input(false);
  readonly canDelete = input(false);
  readonly changed = output<void>();

  protected readonly root = ROOT;
  protected readonly branches = signal<Record<string, Branch>>({});
  protected readonly expanded = signal<Set<string>>(new Set());
  protected readonly counts = signal<Record<string, number>>({});
  protected readonly focused = signal<string | null>(null);
  protected readonly notice = signal('');
  protected readonly expanding = signal(false);
  protected readonly moving = signal<TreeRow | null>(null);
  protected readonly moveQuery = signal('');
  protected readonly destinations = signal<TreeRow[]>([]);
  protected readonly moveError = signal('');

  private readonly tree = computed(() => this.schema().tree!);
  protected readonly groupField = computed(() => this.tree().group_field ?? null);
  protected readonly valueFields = computed(() => (this.tree().value_fields ?? [])
    .map(name => this.schema().fields.find(field => field.fieldname === name))
    .filter((field): field is NonNullable<typeof field> => Boolean(field)));
  private readonly titleField = computed(() => {
    const autoname = this.schema().autoname ?? '';
    return autoname.startsWith('field:') ? autoname.slice('field:'.length).trim() : searchFieldFor(this.schema());
  });

  /** The visible lines, depth first, with "Load more" closing a branch that has more. */
  protected readonly lines = computed<Line[]>(() => {
    const lines: Line[] = [];
    const branches = this.branches();
    const expanded = this.expanded();
    const walk = (parent: string, depth: number) => {
      const branch = branches[parent];
      if (!branch) return;
      for (const row of branch.rows) {
        lines.push({ kind: 'row', row, parent, depth });
        if (expanded.has(row.id)) walk(row.id, depth + 1);
      }
      if (branch.more) lines.push({ kind: 'more', parent, depth });
    };
    walk(ROOT, 0);
    return lines;
  });

  constructor() {
    effect(() => {
      this.documentType();
      this.filters();
      untracked(() => this.reload());
    });
  }

  protected hasChildren(row: TreeRow): boolean {
    return (this.counts()[row.id] ?? 0) > 0;
  }

  /** Starts again from the top, opening the branches that were open. */
  async reload(): Promise<void> {
    const open = [...this.expanded()];
    this.branches.set({});
    this.counts.set({});
    await this.loadBranch(ROOT, 0);
    for (const id of open) {
      if (this.isLoadedRow(id)) await this.loadBranch(id, 0);
    }
  }

  protected async toggle(row: TreeRow): Promise<void> {
    const next = new Set(this.expanded());
    if (next.has(row.id)) {
      next.delete(row.id);
      this.expanded.set(next);
      return;
    }
    next.add(row.id);
    this.expanded.set(next);
    if (!this.branches()[row.id]) await this.loadBranch(row.id, 0);
  }

  protected loadMore(parent: string): void {
    void this.loadBranch(parent, this.branches()[parent]?.rows.length ?? 0);
  }

  protected collapseAll(): void {
    this.expanded.set(new Set());
    this.notice.set('');
  }

  /** Opens every branch down to {@link EXPAND_LEVELS} levels, stopping at {@link EXPAND_ROWS} rows, and says so. */
  protected async expandAll(): Promise<void> {
    this.expanding.set(true);
    this.notice.set('');
    try {
      let level = (this.branches()[ROOT]?.rows ?? []).filter(row => this.hasChildren(row));
      for (let depth = 0; depth < EXPAND_LEVELS && level.length; depth++) {
        const next: TreeRow[] = [];
        for (const row of level) {
          if (this.lines().length >= EXPAND_ROWS) {
            this.notice.set(`Stopped at ${EXPAND_ROWS} rows. Open branches one by one to see more.`);
            return;
          }
          this.expanded.update(open => new Set(open).add(row.id));
          if (!this.branches()[row.id]) await this.loadBranch(row.id, 0);
          next.push(...(this.branches()[row.id]?.rows ?? []).filter(child => this.hasChildren(child)));
        }
        level = next;
      }
      if (level.length) this.notice.set(`Opened ${EXPAND_LEVELS} levels. Open deeper branches one by one.`);
    } finally {
      this.expanding.set(false);
    }
  }

  protected open(row: TreeRow): void {
    void this.router.navigate(['/', DESK_ROUTE, this.documentRoute(), this.documentType(), row.name]);
  }

  protected addChild(row: TreeRow | null): void {
    if (row) this.drafts.setCopyDraft(this.documentType(), { [this.tree().parent_field]: row.id });
    void this.router.navigate(['/', DESK_ROUTE, this.documentRoute(), this.documentType(), 'new']);
  }

  protected startMove(row: TreeRow): void {
    this.moveError.set('');
    this.moveQuery.set('');
    this.destinations.set([]);
    this.moving.set(row);
    void this.searchDestinations('');
  }

  /** Groups (or any record, when the tree has no group field) matching the search, the moved record left out. */
  protected async searchDestinations(text: string): Promise<void> {
    this.moveQuery.set(text);
    const moving = this.moving();
    if (!moving) return;
    const filters: Array<[string, string, string | string[]]> = [];
    if (this.groupField()) filters.push([this.groupField()!, '=', '1']);
    if (text.trim()) filters.push([this.titleField(), 'like', text.trim()]);
    try {
      const result = await firstValueFrom(this.http.getListResult(this.documentType(), {
        limit: 20, offset: 0, filters, count: false, fields: this.fields(), orderBy: this.titleField(), order: 'asc'
      }));
      this.destinations.set(result.rows.map(row => this.toRow(row)).filter(row => row.id !== moving.id));
    } catch {
      this.destinations.set([]);
    }
  }

  protected async move(row: TreeRow, to: TreeRow | null): Promise<void> {
    this.moveError.set('');
    try {
      await firstValueFrom(this.http.updateDocument(this.documentType(), row.name, { [this.tree().parent_field]: to?.id ?? null }));
      this.moving.set(null);
      if (to) this.expanded.update(open => new Set(open).add(to.id));
      await this.reload();
      this.changed.emit();
    } catch (error) {
      this.moveError.set((error as { error?: { detail?: string } })?.error?.detail ?? 'It could not be moved.');
    }
  }

  protected async remove(row: TreeRow): Promise<void> {
    const confirmed = await firstValueFrom(this.overlay.confirm(`Delete ${row.title}?`, 'Delete record'));
    if (!confirmed) return;
    try {
      await firstValueFrom(this.http.deleteDocument(this.documentType(), row.name));
      await this.reload();
      this.changed.emit();
    } catch (error) {
      this.overlay.showError('Not deleted', (error as { error?: { detail?: string } })?.error?.detail ?? 'It could not be deleted.');
    }
  }

  /** Tree grid keys: Up and Down move, Right opens or goes in, Left closes or goes up, Enter opens the record. */
  protected onKey(event: KeyboardEvent): void {
    const rows = this.lines().filter(line => line.kind === 'row');
    const index = rows.findIndex(line => line.row!.id === this.focused());
    if (index < 0) return;
    const line = rows[index];
    const row = line.row!;
    const go = (target: number) => this.focus(rows[Math.max(0, Math.min(rows.length - 1, target))]?.row!.id);
    switch (event.key) {
      case 'ArrowDown': go(index + 1); break;
      case 'ArrowUp': go(index - 1); break;
      case 'Home': go(0); break;
      case 'End': go(rows.length - 1); break;
      case 'ArrowRight':
        if (this.hasChildren(row) && !this.expanded().has(row.id)) void this.toggle(row);
        else if (this.expanded().has(row.id)) go(index + 1);
        break;
      case 'ArrowLeft':
        if (this.expanded().has(row.id)) void this.toggle(row);
        else if (line.parent !== ROOT) this.focus(line.parent);
        break;
      case 'Enter': this.open(row); break;
      default: return;
    }
    event.preventDefault();
  }

  private focus(id: string | undefined): void {
    if (!id) return;
    this.focused.set(id);
    (this.host.nativeElement as HTMLElement).querySelector<HTMLElement>(`[data-tree-id="${CSS.escape(id)}"]`)?.focus();
  }

  private async loadBranch(parent: string, offset: number): Promise<void> {
    const before = this.branches()[parent];
    this.branches.update(all => ({ ...all, [parent]: { rows: before?.rows ?? [], more: before?.more ?? false, loading: true } }));
    const parentField = this.tree().parent_field;
    const filters: Array<[string, string, string | string[]]> = [...this.filters(),
      parent === ROOT ? [parentField, 'is', 'not set'] : [parentField, '=', parent]];
    try {
      const result = await firstValueFrom(this.http.getListResult(this.documentType(), {
        limit: PAGE, offset, filters, count: false, fields: this.fields(),
        orderBy: this.tree().order_field || this.titleField(), order: 'asc'
      }));
      let rows = result.rows.map(row => this.toRow(row));
      // At the top, records whose parent the user cannot read are shown as top records, once.
      if (parent === ROOT && offset === 0 && !this.filters().length) {
        const hidden = await firstValueFrom(this.http.getTreeUnderHidden(this.documentType())).catch(() => [] as string[]);
        if (hidden.length) {
          const extra = await firstValueFrom(this.http.getListResult(this.documentType(), {
            limit: hidden.length, offset: 0, filters: [['id', 'in', hidden]], count: false, fields: this.fields()
          }));
          rows = [...rows, ...extra.rows.map(row => this.toRow(row))];
        }
      }
      await this.labelLinks(rows);
      this.branches.update(all => ({ ...all, [parent]: { rows: [...(offset ? all[parent]?.rows ?? [] : []), ...rows], more: result.rows.length === PAGE, loading: false } }));
      if (rows.length) {
        const counts = await firstValueFrom(this.http.getTreeChildCounts(this.documentType(), rows.map(row => row.id))).catch(() => ({}));
        this.counts.update(all => ({ ...all, ...counts }));
      }
    } catch (error) {
      this.branches.update(all => ({ ...all, [parent]: { rows: before?.rows ?? [], more: false, loading: false } }));
      this.notice.set((error as { error?: { detail?: string } })?.error?.detail ?? 'This part of the tree could not be loaded.');
    }
  }

  /** Only what a tree line shows. */
  private fields(): string[] {
    const tree = this.tree();
    return [...new Set(['id', 'name', this.titleField(), tree.parent_field, tree.group_field, tree.code_field, tree.badge_field,
      ...(tree.value_fields ?? [])].filter((field): field is string => Boolean(field)))];
  }

  private toRow(document: BaobabDocument): TreeRow {
    const tree = this.tree();
    const value = (field: string | null | undefined) => field ? this.display(field, document[field]) : '';
    const group = tree.group_field ? [true, 1, '1', 'true'].includes(document[tree.group_field] as never) : true;
    const name = String(document['name'] ?? '');
    return {
      id: String(document['id'] ?? ''),
      name,
      title: String(document[this.titleField()] ?? '') || name,
      code: value(tree.code_field),
      badge: value(tree.badge_field),
      values: (tree.value_fields ?? []).map(field => value(field)),
      group
    };
  }

  private display(fieldname: string, raw: unknown): string {
    if (raw === null || raw === undefined || raw === '') return '';
    const field = this.schema().fields.find(candidate => candidate.fieldname === fieldname);
    const type = (field?.fieldtype ?? '').toLowerCase();
    if (type === 'check' || type === 'boolean') return raw === true || raw === 1 || raw === '1' ? 'Yes' : 'No';
    if (typeof raw === 'number') return raw.toLocaleString();
    return String(raw);
  }

  /** Link values on the visible rows read as their records' titles: one request per linked type. */
  private async labelLinks(rows: TreeRow[]): Promise<void> {
    const tree = this.tree();
    const shown = [tree.code_field, tree.badge_field, ...(tree.value_fields ?? [])].filter((field): field is string => Boolean(field));
    const links = this.schema().fields.filter(field => shown.includes(field.fieldname) && field.fieldtype.toLowerCase() === 'link' && field.options);
    for (const link of links) {
      const slot = (row: TreeRow): string => link.fieldname === tree.code_field ? row.code
        : link.fieldname === tree.badge_field ? row.badge : row.values[(tree.value_fields ?? []).indexOf(link.fieldname)];
      const ids = [...new Set(rows.map(slot).filter(Boolean))];
      if (!ids.length) continue;
      const titles = await firstValueFrom(this.http.getTitles(link.options!, ids)).catch(() => ({} as Record<string, string>));
      for (const row of rows) {
        const id = slot(row);
        if (!titles[id]) continue;
        if (link.fieldname === tree.code_field) row.code = titles[id];
        else if (link.fieldname === tree.badge_field) row.badge = titles[id];
        else row.values[(tree.value_fields ?? []).indexOf(link.fieldname)] = titles[id];
      }
    }
  }

  private isLoadedRow(id: string): boolean {
    return Object.values(this.branches()).some(branch => branch.rows.some(row => row.id === id));
  }
}

/** The breadcrumb text for a record's place, such as "Holdings › Bank". */
export const treePathText = (ancestors: BaobabTreeNodeRef[]): string => ancestors.map(node => node.title || node.name).join(' › ');
