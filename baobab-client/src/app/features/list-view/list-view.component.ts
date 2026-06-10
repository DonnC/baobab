import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { map, switchMap } from 'rxjs';

import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import { readCellValue } from '../../utils/helpers/list-view.helper';
import { APP_ROUTE, DESK_ROUTE, DEV_MODE_QUERY_PARAM, DEV_MODE_VALUE } from '../../utils/constants/routes.const';
import { FilterBarComponent } from './filter-bar/filter-bar.component';
import { ListViewFacade } from './list-view.facade';

@Component({
  selector: 'app-list-view',
  imports: [RouterLink, FilterBarComponent, StatusBadgeComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './list-view.component.html'
})
export class ListViewComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly facade = inject(ListViewFacade);

  private readonly doctype$ = this.route.paramMap.pipe(map(params => params.get('doctype') ?? 'Task'));

  protected readonly vm = toSignal(
    this.doctype$.pipe(switchMap(doctype => this.facade.load(doctype))),
    { initialValue: null }
  );

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };

  protected readonly pageTitle = computed(() => this.vm()?.schema.resource_label ?? 'Documents');

  protected readValue = readCellValue;
  protected badgeTone = (value: string): 'success' | 'warning' | 'neutral' =>
    /done|complete|approved/i.test(value)
      ? 'success'
      : /pending|draft|review/i.test(value)
        ? 'warning'
        : 'neutral';
}
