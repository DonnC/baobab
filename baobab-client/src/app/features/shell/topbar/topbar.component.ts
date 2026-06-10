import { ChangeDetectionStrategy, Component, input } from '@angular/core';

import { RequestContext } from '../../../data-access/models/baobab-api.models';

@Component({
  selector: 'app-topbar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './topbar.component.html'
})
export class TopbarComponent {
  readonly context = input.required<RequestContext>();
}
