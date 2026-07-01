import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { combineLatest, map, switchMap } from 'rxjs';

import { IconComponent } from '../../shared/ui/icon/icon.component';
import { IconName } from '../../shared/ui/icon/icon.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import { compareCellValue, readCellValue } from '../../utils/helpers/list-view.helper';
import { canManageDocument } from '../../utils/helpers/workspace-catalog.helper';
import { APP_ROUTE, DESK_ROUTE, DEV_MODE_QUERY_PARAM, DEV_MODE_VALUE } from '../../utils/constants/routes.const';
import { DEFAULT_LIST_PAGE_SIZE } from '../../utils/constants/ui-shell.const';
import { FileBrowserComponent } from './file-browser.component';
import { ListViewFacade } from './list-view.facade';

type SortDirection = 'asc' | 'desc';

@Component({
  selector: 'app-list-view',
  imports: [RouterLink, StatusBadgeComponent, IconComponent, FileBrowserComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './list-view.component.html'
})
export class ListViewComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly facade = inject(ListViewFacade);
  private readonly page = signal(0);
  private readonly refreshKey = signal(0);
  protected readonly search = signal('');
  protected readonly columnFilters = signal<Record<string, string>>({});
  protected readonly sortKey = signal<string>('name');
  protected readonly sortDirection = signal<SortDirection>('asc');

  private readonly doctype$ = this.route.paramMap.pipe(map(params => params.get('doctype') ?? 'Task'));

  protected readonly vm = toSignal(
    combineLatest([this.doctype$, toObservable(this.page), toObservable(this.refreshKey)]).pipe(
      switchMap(([doctype, page]) => this.facade.load(doctype, page, DEFAULT_LIST_PAGE_SIZE))
    ),
    { initialValue: null }
  );

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };
  protected readonly pageTitle = computed(() => this.vm()?.schema.resource_label ?? 'Documents');
  protected readonly pageMeta = computed(() => {
    const current = this.vm();
    if (!current) {
      return '0 records';
    }

    return `${current.rows.length} records | Page ${current.page + 1}`;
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
  protected readonly canManageCurrentDocument = computed(() => {
    const current = this.vm();
    return current ? canManageDocument(current.doctype, current.schema.module) : false;
  });
  protected readonly isFileView = computed(() => this.vm()?.doctype === 'File');
  protected readonly visibleRows = computed(() => {
    const current = this.vm();
    if (!current) {
      return [];
    }

    const query = this.search().trim().toLowerCase();
    const filters = this.columnFilters();
    const rows = current.rows.filter(row => {
      const matchesQuery = !query || current.columns.some(column => readCellValue(row, column.key).toLowerCase().includes(query));
      if (!matchesQuery) {
        return false;
      }

      return current.columns.every(column => {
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
  protected badgeTone = (value: string): 'success' | 'warning' | 'neutral' =>
    /done|complete|approved/i.test(value)
      ? 'success'
      : /pending|draft|review/i.test(value)
        ? 'warning'
        : 'neutral';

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

  protected updateColumnFilter(key: string, value: string): void {
    this.columnFilters.update(current => ({
      ...current,
      [key]: value
    }));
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

  protected moduleLabel(): string {
    return this.vm()?.schema.module.replace(/[-_]/g, ' ').toUpperCase() ?? 'WORKSPACE';
  }
}
