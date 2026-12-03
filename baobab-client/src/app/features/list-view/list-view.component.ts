import { ChangeDetectionStrategy, Component, ElementRef, HostListener, computed, effect, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { combineLatest, map, switchMap } from 'rxjs';

import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { Datetime } from '../../shared/ui/datetime/datetime';
import { IconName } from '../../shared/ui/icon/icon.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import { ListViewColumn } from '../../utils/helpers/list-view.helper';
import { buildCellDisplay, compareCellValue, isExportableListField, readCellValue } from '../../utils/helpers/list-view.helper';
import { canManageDocument, resolveDocumentPermission } from '../../utils/helpers/workspace-catalog.helper';
import { APP_ROUTE, DESK_ROUTE, DEV_MODE_QUERY_PARAM, DEV_MODE_VALUE } from '../../utils/constants/routes.const';
import { DEFAULT_LIST_PAGE_SIZE } from '../../utils/constants/ui-shell.const';
import { ShellStateService } from '../shell/shell-state.service';
import { FileBrowserComponent } from './file-browser.component';
import { ListViewFacade } from './list-view.facade';

type SortDirection = 'asc' | 'desc';
@Component({
  selector: 'app-list-view',
  imports: [RouterLink, StatusBadgeComponent, IconComponent, FileBrowserComponent, Datetime],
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
  private readonly overlay = inject(OverlayManagerService);
  private readonly shellState = inject(ShellStateService);
  private readonly host = inject(ElementRef<HTMLElement>);
  private readonly page = signal(0);
  private readonly refreshKey = signal(0);
  protected readonly search = signal('');
  protected readonly columnFilters = signal<Record<string, string>>({});
  protected readonly sortKey = signal<string>('created_at');
  protected readonly sortDirection = signal<SortDirection>('desc');
  protected readonly exportMenuOpen = signal(false);
  protected readonly columnMenuOpen = signal(false);
  protected readonly selectedColumnKeys = signal<string[]>([]);

  private readonly documentType$ = this.route.paramMap.pipe(
    map(params => params.get('documentType') ?? this.route.snapshot.data['documentType'] ?? 'Task')
  );

  protected readonly vm = toSignal(
    combineLatest([this.documentType$, toObservable(this.page), toObservable(this.refreshKey)]).pipe(
      switchMap(([documentType, page]) => this.facade.load(documentType, page, DEFAULT_LIST_PAGE_SIZE))
    ),
    { initialValue: null }
  );
  private readonly status = toSignal(this.shellState.status$, { initialValue: null });

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };
  protected readonly pageTitle = computed(() => this.vm()?.schema.resource_label ?? 'Documents');
  protected readonly pageMeta = computed(() => {
    const current = this.vm();
    if (!current) {
      return '0 records';
    }

    const count = current.rows.length;
    const module = current.schema.module === 'core' ? 'Core' : this.titleCase(current.schema.module);
    return `${module} · ${count} ${count === 1 ? 'record' : 'records'}${current.page > 0 ? ` · page ${current.page + 1}` : ''}`;
  });
  protected readonly pageRange = computed(() => {
    const current = this.vm();
    if (!current || current.rows.length === 0) {
      return 'No records yet';
    }

    const start = current.page * current.pageSize + 1;
    const end = current.page * current.pageSize + current.rows.length;
    return `${start}-${end}`;
  });
  protected readonly canDesignCurrentDocument = computed(() => {
    const current = this.vm();
    return current ? canManageDocument(current.documentType, current.schema.module, this.status()) : false;
  });
  protected readonly canCreateCurrentDocument = computed(() => {
    const current = this.vm();
    return current
      ? resolveDocumentPermission(this.status(), current.documentType).create && !Boolean(current.schema.user_cannot_create)
      : false;
  });
  protected readonly isFileView = computed(() => this.vm()?.documentType === 'File');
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
  protected readonly exportableColumns = computed(() => this.activeColumns().filter(column => isExportableListField(column.fieldtype)));
  protected readonly visibleRows = computed(() => {
    const current = this.vm();
    if (!current) {
      return [];
    }

    const query = this.search().trim().toLowerCase();
    const filters = this.columnFilters();
    const rows = current.rows.filter(row => {
      const matchesQuery = !query || this.activeColumns().some(column => readCellValue(row, column.key).toLowerCase().includes(query));
      if (!matchesQuery) {
        return false;
      }

      return this.activeColumns().every(column => {
        const filter = (filters[column.key] ?? '').trim().toLowerCase();
        return !filter || readCellValue(row, column.key).toLowerCase().includes(filter);
      });
    });

    const sortKey = this.sortKey();
    const direction = this.sortDirection() === 'asc' ? 1 : -1;
    return [...rows].sort((left, right) => {
      const leftValue = compareCellValue(left, sortKey);
      const rightValue = compareCellValue(right, sortKey);
      if (leftValue === rightValue) {
        return 0;
      }
      return leftValue > rightValue ? direction : -direction;
    });
  });
  protected readonly filteredRange = computed(() => {
    const total = this.visibleRows().length;
    return total === 0 ? 'No records yet' : `1-${total}`;
  });

  protected readValue = readCellValue;
  protected cellDisplay = buildCellDisplay;
  protected isStatusColumn = (key: string): boolean => key === 'docstatus' || key === 'status';
  protected isBooleanColumn = (fieldtype?: string | null): boolean => {
    const normalized = fieldtype?.trim().toLowerCase() ?? '';
    return normalized === 'boolean' || normalized === 'check';
  };
  protected booleanValue = (row: Record<string, unknown>, key: string): boolean => {
    const value = row[key];
    return value === true || value === 1 || value === '1' || value === 'true';
  };
  protected badgeTone = (value: string): 'success' | 'warning' | 'neutral' | 'danger' =>
    /done|complete|approved|success|active|yes|true|closed|resolved/i.test(value)
      ? 'success'
      : /todo|new|pending|draft|review|progress|hold|waiting|planning|queued/i.test(value)
        ? 'warning'
        : /open/i.test(value)
          ? 'neutral'
          : /fail|failed|error|reject|rejected|cancel|false|no/i.test(value)
            ? 'danger'
            : 'neutral';

  constructor() {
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
    this.page.update(current => Math.max(0, current - 1));
  }

  protected nextPage(): void {
    if (!this.vm()?.hasNextPage) {
      return;
    }

    this.page.update(current => current + 1);
  }

  protected refresh(): void {
    this.refreshKey.update(current => current + 1);
  }

  protected toggleExportMenu(): void {
    this.exportMenuOpen.update(current => !current);
    this.columnMenuOpen.set(false);
  }

  protected toggleColumnMenu(): void {
    this.columnMenuOpen.update(current => !current);
    this.exportMenuOpen.set(false);
  }

  @HostListener('document:mousedown', ['$event'])
  protected onDocumentMouseDown(event: MouseEvent): void {
    const target = event.target;
    if (!(target instanceof Node)) {
      return;
    }

    if (!this.host.nativeElement.contains(target)) {
      this.exportMenuOpen.set(false);
      this.columnMenuOpen.set(false);
      return;
    }

    const element = target instanceof Element ? target : target.parentElement;
    if (element?.closest('[data-list-popover-trigger], [data-list-popover-panel]')) {
      return;
    }

    this.exportMenuOpen.set(false);
    this.columnMenuOpen.set(false);
  }

  protected updateColumnFilter(key: string, value: string): void {
    this.columnFilters.update(current => ({
      ...current,
      [key]: value
    }));
  }

  /** The whole row opens the record; links, buttons, fields and text selections keep their own behaviour. */
  protected openRow(documentType: string, name: unknown, event: MouseEvent): void {
    const target = event.target as HTMLElement | null;
    if (!name || target?.closest('a, button, input, select, textarea, label') || window.getSelection()?.toString()) return;
    const path = ['/', this.deskRoute, this.appRoute, documentType, String(name)];
    if (event.ctrlKey || event.metaKey) {
      window.open(this.router.serializeUrl(this.router.createUrlTree(path)), '_blank', 'noopener');
      return;
    }
    void this.router.navigate(path);
  }

  protected toggleSort(key: string): void {
    if (this.sortKey() === key) {
      this.sortDirection.update(current => current === 'asc' ? 'desc' : 'asc');
      return;
    }

    this.sortKey.set(key);
    this.sortDirection.set('asc');
  }

  protected sortIcon(key: string): IconName {
    if (this.sortKey() !== key) {
      return 'arrow-up-down';
    }

    return this.sortDirection() === 'asc' ? 'chevron-up' : 'chevron-down';
  }

  private titleCase(value: string): string {
    const words = value.replace(/[-_]+/g, ' ').trim();
    return words.charAt(0).toUpperCase() + words.slice(1);
  }

  protected hasColumnFilters(): boolean {
    return Object.values(this.columnFilters()).some(value => !!value?.trim());
  }

  protected moduleLabel(): string {
    return this.vm()?.schema.module.replace(/[-_]/g, ' ').toUpperCase() ?? 'WORKSPACE';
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
    this.columnMenuOpen.set(false);
  }

  protected exportRows(): void {
    const current = this.vm();
    if (!current) {
      return;
    }

    const columns = this.exportableColumns();
    if (columns.length === 0) {
      this.overlay.showInfo('Nothing To Export', 'This view only has non-exportable columns loaded.');
      return;
    }
    const allVisibleRows = this.visibleRows();
    const rows = allVisibleRows.slice(0, 200).map(row =>
      Object.fromEntries(columns.map(column => [column.label, readCellValue(row, column.key)]))
    );
    const filename = `${current.documentType}-${new Date().toISOString().slice(0, 10)}`;
    if (allVisibleRows.length > 200) {
      this.overlay.showInfo('CSV Export Limited', 'This export includes the first 200 loaded rows only.');
    }
    this.downloadBlob(
      new Blob([this.toCsv(columns.map(column => column.label), rows)], { type: 'text/csv;charset=utf-8;' }),
      `${filename}.csv`
    );
    this.exportMenuOpen.set(false);
  }

  private persistSelectedColumns(keys: string[]): void {
    const documentType = this.vm()?.documentType;
    if (!documentType) {
      return;
    }
    this.selectedColumnKeys.set(keys);
    globalThis.localStorage?.setItem(`baobab:list-columns:${documentType}`, JSON.stringify(keys));
  }

  private toCsv(headers: string[], rows: Array<Record<string, string>>): string {
    const escape = (value: string) => `"${value.replace(/"/g, '""')}"`;
    const lines = [
      headers.map(escape).join(','),
      ...rows.map(row => headers.map(header => escape(String(row[header] ?? ''))).join(','))
    ];
    return lines.join('\r\n');
  }

  private downloadBlob(blob: Blob, filename: string): void {
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = filename;
    link.click();
    URL.revokeObjectURL(url);
  }
}
