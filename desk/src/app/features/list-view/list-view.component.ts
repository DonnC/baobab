import { ListPlaces } from '../../core/navigation/list-places.service';
import { ChangeDetectionStrategy, Component, ElementRef, HostListener, computed, effect, inject, signal, untracked } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { catchError, combineLatest, debounceTime, distinctUntilChanged, firstValueFrom, map, of, switchMap } from 'rxjs';
import { BbDatetime, BbEmptyState, BbIcon, BbOverlay, BbStatusBadge, IconName } from '@baobab/ui-angular';

import { LoadFailure, loadFailure } from '../../core/errors/load-failure';
import { ListViewColumn } from '../../utils/helpers/list-view.helper';
import { buildCellDisplay, isExportableListField, readCellValue } from '../../utils/helpers/list-view.helper';
import {
  ListFilter,
  ListFilterField,
  ListOrder,
  decodeFilters,
  describeFilter,
  encodeFilters,
  listFilterFields,
  searchFieldFor,
  toServerFilters,
  withSearch
} from '../../utils/helpers/list-filter.helper';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { LinkChoice, ListFilterPanelComponent } from './list-filter-panel.component';
import { canCustomizeDocument, canManageDocument, resolveDocumentPermission } from '../../utils/helpers/workspace-catalog.helper';
import { FinalBulkMenuComponent } from '../final-documents/final-bulk-menu.component';
import { APP_ROUTE, CORE_DOCUMENTS_ROUTE, CUSTOMIZE_ROUTE, DEFAULT_DOCUMENT_VIEW_DATA_KEY, DESK_ROUTE, DEV_MODE_QUERY_PARAM, DEV_MODE_VALUE } from '../../utils/constants/routes.const';
import { DEFAULT_LIST_PAGE_SIZE } from '../../utils/constants/ui-shell.const';
import { AppHomeService } from '../module-home/app-home.service';
import { ShellStateService } from '../shell/shell-state.service';
import { FileBrowserComponent } from './files/file-browser.component';
import { TreeViewComponent } from './tree-view.component';
import { ListViewFacade } from './list-view.facade';
import { ListSelection } from './list-selection';

/** Most records one export downloads; the list API serves at most this many per request. */
/** Where the List or Tree choice for a tree type is kept, per document type. */
const TREE_CHOICE_KEY = 'baobab.treeView.';

@Component({
  selector: 'app-list-view',
  imports: [RouterLink, BbStatusBadge, BbIcon, FileBrowserComponent, TreeViewComponent, BbDatetime, ListFilterPanelComponent, BbEmptyState, FinalBulkMenuComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './list-view.component.html',
  host: {
    class: 'flex min-h-0 flex-1 flex-col overflow-hidden'
  }
})
export class ListViewComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly facade = inject(ListViewFacade);
  private readonly overlay = inject(BbOverlay);
  private readonly shellState = inject(ShellStateService);
  private readonly host = inject(ElementRef<HTMLElement>);
  private readonly http = inject(BaobabHttpService);
  private readonly homes = inject(AppHomeService);
  private readonly refreshKey = signal(0);
  protected readonly exportMenuOpen = signal(false);
  protected readonly homeMenuOpen = signal(false);
  protected readonly columnMenuOpen = signal(false);
  protected readonly filterPanelOpen = signal(false);
  protected readonly selectedColumnKeys = signal<string[]>([]);
  protected readonly linkChoices = signal<Record<string, LinkChoice[]>>({});
  /** Titles of linked records named in the filters (such as a unit opened from a tree), read once by id. */
  private readonly filterTitles = signal<Record<string, string>>({});

  private readonly documentType$ = this.route.paramMap.pipe(
    map(params => params.get('documentType') ?? this.route.snapshot.data['documentType'] ?? 'Task')
  );
  private readonly query = toSignal(this.route.queryParamMap, { requireSync: true });
  private readonly listPlaces = inject(ListPlaces);
  /** Remembers where this list is, for the record's Back to list. */
  private readonly rememberPlace = effect(() => {
    const query = this.query();
    const documentType = this.vm()?.documentType;
    if (!documentType) return;
    untracked(() => this.listPlaces.remember(documentType,
      Object.fromEntries(query.keys.map(key => [key, query.get(key) ?? '']).filter(([, value]) => value !== ''))));
  });

  /** Filters, search, sort and page live in the address, so going back to a list keeps them. */
  protected readonly filters = computed(() => decodeFilters(this.query().get('filters')));
  protected readonly search = computed(() => this.query().get('q') ?? '');
  protected readonly order = computed<ListOrder | null>(() => {
    const sort = this.query().get('sort')?.trim();
    if (!sort) {
      return null;
    }
    return sort.startsWith('-') ? { field: sort.slice(1), direction: 'desc' } : { field: sort, direction: 'asc' };
  });
  private readonly page = computed(() => Math.max(0, Number(this.query().get('page') ?? '1') - 1 || 0));
  private readonly searchInput = signal<string | null>(null);

  /** Why the list could not be opened; null while it loads or once it shows. */
  protected readonly loadFailure = signal<LoadFailure | null>(null);
  protected readonly vm = toSignal(
    combineLatest([this.documentType$, toObservable(this.query), toObservable(this.refreshKey)]).pipe(
      switchMap(([documentType]) => {
        this.loadFailure.set(null);
        return this.facade.load(
          documentType,
          this.page(),
          DEFAULT_LIST_PAGE_SIZE,
          this.filters(),
          this.order(),
          this.search(),
          storedColumns(documentType)
        ).pipe(catchError((error: unknown) => {
          this.loadFailure.set(loadFailure(error));
          return of(null);
        }));
      })
    ),
    { initialValue: null }
  );
  private readonly status = toSignal(this.shellState.status$, { initialValue: null });

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly defaultDocumentView = Boolean(this.route.snapshot.data[DEFAULT_DOCUMENT_VIEW_DATA_KEY]);
  protected readonly documentRoute = this.route.snapshot.data[DEFAULT_DOCUMENT_VIEW_DATA_KEY] ? CORE_DOCUMENTS_ROUTE : APP_ROUTE;
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };
  protected readonly pageTitle = computed(() => this.vm()?.schema.resource_label ?? 'Documents');
  protected readonly pageMeta = computed(() => {
    const current = this.vm();
    if (!current) {
      return '';
    }
    const module = this.shellState.moduleLabel(current.schema.module);
    if (current.atLeast !== null) {
      return `${module} · ${current.atLeast.toLocaleString()}+ ${this.isFiltered() ? 'matching' : 'records'}`;
    }
    if (current.total === null) {
      return module;
    }
    const noun = current.total === 1 ? 'record' : 'records';
    return `${module} · ${current.total.toLocaleString()} ${this.isFiltered() ? 'matching' : noun}`;
  });
  protected readonly pageRange = computed(() => {
    const current = this.vm();
    if (!current || current.rows.length === 0) {
      return '';
    }
    const start = current.page * current.pageSize + 1;
    const end = current.page * current.pageSize + current.rows.length;
    if (current.atLeast !== null) return `${start}–${end} of ${current.atLeast.toLocaleString()}+`;
    return current.total === null ? `${start}–${end}` : `${start}–${end} of ${current.total.toLocaleString()}`;
  });
  protected readonly filterFields = computed<ListFilterField[]>(() => {
    const current = this.vm();
    return current ? listFilterFields(current.schema) : [];
  });
  protected readonly searchField = computed(() => {
    const current = this.vm();
    const fieldname = current ? searchFieldFor(current.schema) : 'name';
    return this.filterFields().find(field => field.fieldname === fieldname) ?? null;
  });
  protected readonly searchPlaceholder = computed(() => {
    const label = this.searchField()?.label ?? 'ID';
    return `Search ${label === 'ID' ? label : label.toLowerCase()}`;
  });
  // A filter that arrives in the address names a record by id; fetch only those titles, for the chips.
  private readonly loadFilterTitles = effect(() => {
    const fields = this.filterFields();
    const known = untracked(() => this.filterTitles());
    const wanted = new Map<string, string[]>();
    for (const filter of this.filters()) {
      const linkTo = fields.find(candidate => candidate.fieldname === filter.field)?.linkTo;
      if (!linkTo || typeof filter.value !== 'string' || known[filter.value] || !/^[0-9a-f-]{36}$/i.test(filter.value)) continue;
      wanted.set(linkTo, [...(wanted.get(linkTo) ?? []), filter.value]);
    }
    for (const [documentType, ids] of wanted) {
      this.http.getTitles(documentType, ids).subscribe({
        next: titles => this.filterTitles.update(all => ({ ...all, ...titles })),
        error: () => undefined
      });
    }
  });
  protected readonly filterChips = computed(() => {
    const fields = this.filterFields();
    const choices = this.linkChoices();
    return this.filters().map((filter, index) => {
      const field = fields.find(candidate => candidate.fieldname === filter.field);
      const linkTitle = field?.linkTo && typeof filter.value === 'string'
        ? choices[field.linkTo]?.find(choice => choice.id === filter.value)?.title ?? this.filterTitles()[filter.value]
        : undefined;
      return { index, label: describeFilter(filter, field, linkTitle) };
    });
  });
  protected readonly isFiltered = computed(() => this.filters().length > 0 || this.search().trim().length > 0);
  /** Virtual documents list through their own storage, which may not sort. */
  protected readonly canSort = computed(() => !this.vm()?.schema.virtual_document);
  protected readonly canDesignCurrentDocument = computed(() => {
    const current = this.vm();
    return current ? canManageDocument(current.documentType, current.schema.module, this.status()) : false;
  });
  protected readonly canCustomizeCurrentDocument = computed(() => {
    const current = this.vm();
    return current ? canCustomizeDocument(current.documentType, current.schema.module, this.status()) : false;
  });
  protected readonly customizeRoute = CUSTOMIZE_ROUTE;
  protected readonly canCreateCurrentDocument = computed(() => {
    const current = this.vm();
    return current
      ? resolveDocumentPermission(this.status(), current.documentType).create && !Boolean(current.schema.user_cannot_create) && !current.schema.read_only
      : false;
  });
  /** Final documents submit and cancel from the list, over what its filters match; each record is checked on the server. */
  protected readonly bulkFinal = computed(() => {
    const current = this.vm();
    return Boolean(current?.schema.submittable) && resolveDocumentPermission(this.status(), current!.documentType).write;
  });
  protected readonly serverFilters = computed(() => {
    const current = this.vm();
    return current ? toServerFilters(withSearch(current.schema, this.filters(), this.search())) : [];
  });
  /** An import adds records or changes existing ones, so either right is enough to open it. */
  protected readonly canImportCurrentDocument = computed(() => {
    const current = this.vm();
    if (!current || current.schema.module === 'core' || current.schema.virtual_document || current.schema.user_cannot_create) return false;
    const permission = resolveDocumentPermission(this.status(), current.documentType);
    return permission.create || permission.write;
  });
  protected readonly isFileView = computed(() => !this.defaultDocumentView && this.vm()?.documentType === 'File');
  /** Tree types open as a tree unless the person chose the list; a search always shows matching records as a list. */
  private readonly treeChoice = signal<Record<string, boolean>>({});
  protected readonly isTreeType = computed(() => Boolean(this.vm()?.schema.tree));
  protected readonly treeMode = computed(() => {
    const current = this.vm();
    if (!current?.schema.tree || this.search()) return false;
    return this.treeChoice()[current.documentType] ?? localStorage.getItem(TREE_CHOICE_KEY + current.documentType) !== 'list';
  });
  protected readonly treeFilters = computed(() => toServerFilters(this.filters()), { equal: (a, b) => JSON.stringify(a) === JSON.stringify(b) });
  protected readonly canDeleteCurrentDocument = computed(() => {
    const current = this.vm();
    return current ? resolveDocumentPermission(this.status(), current.documentType).delete && !current.schema.read_only : false;
  });

  protected showTree(tree: boolean): void {
    const documentType = this.vm()?.documentType;
    if (!documentType) return;
    localStorage.setItem(TREE_CHOICE_KEY + documentType, tree ? 'tree' : 'list');
    this.treeChoice.update(choices => ({ ...choices, [documentType]: tree }));
  }
  protected readonly availableColumns = computed<ListViewColumn[]>(() => {
    const current = this.vm();
    if (!current) {
      return [];
    }

    const extras: ListViewColumn[] = current.schema.fields.map(field => ({
      key: field.fieldname,
      label: field.label,
      fieldtype: field.fieldtype
    }));
    const seen = new Set<string>();
    return [...current.columns, ...extras].filter(column => {
      if (seen.has(column.key)) {
        return false;
      }
      seen.add(column.key);
      return true;
    });
  });
  protected readonly activeColumns = computed(() => {
    const available = this.availableColumns();
    const selected = this.selectedColumnKeys();
    if (selected.length === 0) {
      return available.filter(column => this.vm()?.columns.some(base => base.key === column.key));
    }

    const selectedSet = new Set(selected);
    return available.filter(column => selectedSet.has(column.key));
  });
  protected readonly hasIdColumn = computed(() => this.activeColumns().some(column => column.key === 'name'));
  protected readonly exportableColumns = computed(() => this.activeColumns().filter(column => isExportableListField(column.fieldtype)));
  protected readonly visibleRows = computed(() => this.vm()?.rows ?? []);
  /** Rows ticked on this page, for the final-document actions; cleared whenever the rows shown change. */
  protected readonly selection = new ListSelection();
  protected readonly shownNames = computed(() => this.visibleRows().map(row => this.rowName(row)));
  protected readonly rowName = (row: Record<string, unknown>): string => String(row['name']);

  protected readValue = readCellValue;
  protected cellDisplay = buildCellDisplay;
  protected isStatusColumn = (key: string): boolean => key === 'docstatus' || /(^|_)(status|state)$/.test(key);
  protected isBooleanColumn = (fieldtype?: string | null): boolean => {
    const normalized = fieldtype?.trim().toLowerCase() ?? '';
    return normalized === 'boolean' || normalized === 'check';
  };
  protected booleanValue = (row: Record<string, unknown>, key: string): boolean => {
    const value = row[key];
    return value === true || value === 1 || value === '1' || value === 'true';
  };

  constructor() {
    effect(() => {
      this.visibleRows();
      untracked(() => this.selection.clear());
    });
    toObservable(this.searchInput).pipe(
      map(value => value?.trim() ?? null),
      debounceTime(300),
      distinctUntilChanged()
    ).subscribe(value => {
      if (value !== null && value !== this.search()) {
        this.navigate({ q: value || null, page: null }, false);
      }
    });
    effect(() => {
      // A single document has one record and no list: open its form instead.
      const current = this.vm();
      if (current?.schema.single) {
        void this.router.navigate(['/', this.deskRoute, this.documentRoute, current.documentType, current.documentType],
          { replaceUrl: true });
      }
    });
    effect(() => {
      const documentType = this.vm()?.documentType;
      if (!documentType) {
        return;
      }

      const stored = globalThis.localStorage?.getItem(`baobab:list-columns:${documentType}`);
      if (!stored) {
        this.selectedColumnKeys.set([]);
        return;
      }

      try {
        const parsed = JSON.parse(stored);
        this.selectedColumnKeys.set(Array.isArray(parsed) ? parsed : []);
      } catch {
        this.selectedColumnKeys.set([]);
      }
    });
  }

  protected previousPage(): void {
    const page = this.page();
    this.navigate({ page: page > 1 ? page : null });
  }

  protected nextPage(): void {
    if (!this.vm()?.hasNextPage) {
      return;
    }
    this.navigate({ page: this.page() + 2 });
  }

  protected setSearch(value: string): void {
    this.searchInput.set(value);
  }

  protected toggleFilterPanel(): void {
    this.filterPanelOpen.update(current => !current);
    this.exportMenuOpen.set(false);
    this.homeMenuOpen.set(false);
    this.columnMenuOpen.set(false);
  }

  protected applyFilters(filters: ListFilter[]): void {
    this.filterPanelOpen.set(false);
    this.navigate({ filters: encodeFilters(filters), page: null });
  }

  protected removeFilter(index: number): void {
    this.navigate({ filters: encodeFilters(this.filters().filter((_, position) => position !== index)), page: null });
  }

  protected clearFilters(): void {
    this.searchInput.set('');
    this.navigate({ filters: null, q: null, page: null });
  }

  protected rememberLinkChoices(event: { documentType: string; choices: LinkChoice[] }): void {
    this.linkChoices.update(current => ({ ...current, [event.documentType]: event.choices }));
  }

  protected refresh(): void {
    this.refreshKey.update(current => current + 1);
  }

  protected toggleHomeMenu(): void {
    const open = !this.homeMenuOpen();
    this.closePopovers();
    this.homeMenuOpen.set(open);
  }

  /** The list as it is filtered and sorted now, as a block on the person's own home of this app. */
  protected async addToHome(label: string, type: string): Promise<void> {
    const current = this.vm();
    if (!current || !label.trim()) {
      return;
    }
    const filters = withSearch(current.schema, this.filters(), this.search()).map(({ field, op, value }) =>
      ({ field, op, value: Array.isArray(value) ? value.join(', ') : value }));
    const order = this.order();
    const sort = type === 'List' && order ? { order_by: order.field, order: order.direction } : {};
    this.homeMenuOpen.set(false);
    await this.homes.add(current.schema.module, {
      type, label: label.trim(), settings: { document: current.documentType, ...(filters.length ? { filters } : {}), ...sort, ...(type === 'Shortcut' && filters.length ? { count: '{}' } : {}) }
    });
    this.overlay.showSuccess('Added to home', `${label.trim()} is on your ${this.shellState.moduleLabel(current.schema.module)} home.`);
  }

  protected toggleExportMenu(): void {
    this.homeMenuOpen.set(false);
    this.exportMenuOpen.update(current => !current);
    this.columnMenuOpen.set(false);
    this.filterPanelOpen.set(false);
  }

  protected toggleColumnMenu(): void {
    this.columnMenuOpen.update(current => !current);
    this.exportMenuOpen.set(false);
    this.homeMenuOpen.set(false);
    this.filterPanelOpen.set(false);
  }

  @HostListener('document:mousedown', ['$event'])
  protected onDocumentMouseDown(event: MouseEvent): void {
    const target = event.target;
    if (!(target instanceof Node)) {
      return;
    }

    if (!this.host.nativeElement.contains(target)) {
      this.closePopovers();
      return;
    }

    const element = target instanceof Element ? target : target.parentElement;
    if (element?.closest('[data-list-popover-trigger], [data-list-popover-panel]')) {
      return;
    }

    this.closePopovers();
  }

  private closePopovers(): void {
    this.exportMenuOpen.set(false);
    this.homeMenuOpen.set(false);
    this.columnMenuOpen.set(false);
    this.filterPanelOpen.set(false);
  }

  /** The whole row opens the record; links, buttons, fields and text selections keep their own behaviour. */
  protected openRow(documentType: string, name: unknown, event: MouseEvent): void {
    const target = event.target as HTMLElement | null;
    if (!name || target?.closest('a, button, input, select, textarea, label') || window.getSelection()?.toString()) return;
    const path = ['/', this.deskRoute, this.documentRoute, documentType, String(name)];
    if (event.ctrlKey || event.metaKey) {
      window.open(this.router.serializeUrl(this.router.createUrlTree(path)), '_blank', 'noopener');
      return;
    }
    void this.router.navigate(path);
  }

  /** Ascending, then descending, then back to newest first. */
  protected toggleSort(key: string): void {
    if (!this.canSort()) {
      return;
    }
    const current = this.order();
    const sort = current?.field !== key ? key : current.direction === 'asc' ? `-${key}` : null;
    this.navigate({ sort, page: null });
  }

  protected sortIcon(key: string): IconName {
    const current = this.order();
    if (current?.field !== key) {
      return 'arrow-up-down';
    }
    return current.direction === 'asc' ? 'chevron-up' : 'chevron-down';
  }

  protected isSorted(key: string): boolean {
    return this.order()?.field === key;
  }

  protected isColumnSelected(key: string): boolean {
    const selected = this.selectedColumnKeys();
    if (selected.length === 0) {
      return this.vm()?.columns.some(column => column.key === key) ?? false;
    }
    return selected.includes(key);
  }

  protected toggleColumn(key: string): void {
    const baseline = this.selectedColumnKeys().length === 0
      ? this.vm()?.columns.map(column => column.key) ?? []
      : this.selectedColumnKeys();
    const next = new Set(baseline);
    if (next.has(key)) {
      next.delete(key);
    } else {
      next.add(key);
    }
    this.persistSelectedColumns([...next]);
  }

  protected resetColumns(): void {
    const documentType = this.vm()?.documentType;
    if (documentType) {
      globalThis.localStorage?.removeItem(`baobab:list-columns:${documentType}`);
    }
    this.selectedColumnKeys.set([]);
    this.refresh();
    this.columnMenuOpen.set(false);
  }

  /**
   * Exports every record matching the current filters, columns and order. The server writes the file in a background
   * job, as the person asking may read the records, and sends a notification with the file when it is ready.
   */
  protected async exportRows(format: 'csv' | 'xlsx' | 'pdf' = 'csv'): Promise<void> {
    const current = this.vm();
    if (!current) {
      return;
    }
    const columns = this.exportableColumns();
    if (columns.length === 0) {
      this.overlay.showInfo('Nothing to export', 'None of the visible columns can go in a file.');
      return;
    }
    this.exportMenuOpen.set(false);
    this.homeMenuOpen.set(false);
    try {
      await firstValueFrom(this.http.startListExport(current.documentType, {
        columns: columns.map(column => ({ key: column.key, label: column.label })),
        filters: toServerFilters(withSearch(current.schema, this.filters(), this.search())),
        orderBy: this.order()?.field ?? null,
        descending: this.order()?.direction === 'desc',
        format
      }));
      this.overlay.showInfo('Export started', 'You will get a notification with the file when it is ready.');
    } catch (error) {
      const detail = (error as { error?: { detail?: string } })?.error?.detail;
      this.overlay.showInfo('Export not started', detail ?? 'The export could not be started. Try again.');
    }
  }

  private navigate(changes: Record<string, string | number | null>, step = true): void {
    // Paging, sorting and filtering are steps the browser's Back retraces; typing a search only updates the address.
    void this.router.navigate([], { relativeTo: this.route, queryParams: changes, queryParamsHandling: 'merge', replaceUrl: !step });
  }

  private persistSelectedColumns(keys: string[]): void {
    const documentType = this.vm()?.documentType;
    if (!documentType) {
      return;
    }
    this.selectedColumnKeys.set(keys);
    globalThis.localStorage?.setItem(`baobab:list-columns:${documentType}`, JSON.stringify(keys));
    this.refresh();
  }

}

/** The columns this person chose for a list, or null for its defaults. */
function storedColumns(documentType: string): string[] | null {
  try {
    const parsed = JSON.parse(globalThis.localStorage?.getItem(`baobab:list-columns:${documentType}`) ?? 'null');
    return Array.isArray(parsed) && parsed.length ? parsed.filter(key => typeof key === 'string') : null;
  } catch {
    return null;
  }
}
