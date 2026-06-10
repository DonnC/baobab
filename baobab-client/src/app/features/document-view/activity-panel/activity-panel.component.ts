import { ChangeDetectionStrategy, Component, input } from '@angular/core';

import { ActivityItem } from '../document-view.facade';

@Component({
  selector: 'app-activity-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './activity-panel.component.html'
})
export class ActivityPanelComponent {
  readonly items = input<ActivityItem[]>([]);
}
