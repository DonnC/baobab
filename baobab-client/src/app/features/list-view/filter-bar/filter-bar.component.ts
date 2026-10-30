import { ChangeDetectionStrategy, Component, input } from '@angular/core';

import { ListViewColumn } from '../../../utils/helpers/list-view.helper';

@Component({
  selector: 'app-filter-bar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './filter-bar.component.html'
})
export class FilterBarComponent {
  readonly documentType = input.required<string>();
  readonly columns = input<ListViewColumn[]>([]);
}
