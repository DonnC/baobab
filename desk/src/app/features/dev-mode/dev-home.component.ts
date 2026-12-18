import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';

import { RequestContextService } from '../../core/auth/request-context.service';
import { AppHomeComponent } from '../module-home/app-home.component';
import { DESK_HOME } from '../module-home/app-home.service';

/** Desk's first page: a home like an app's, which starts with the apps. */
@Component({
  selector: 'app-dev-home',
  imports: [AppHomeComponent, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dev-home.component.html'
})
export class DevHomeComponent {
  protected readonly deskHome = DESK_HOME;
  private readonly actor = inject(RequestContextService).actor;

  protected readonly greeting = computed(() => {
    const hour = new Date().getHours();
    const part = hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening';
    const name = this.actor().split('@')[0].split(/[._-]/)[0];
    return name ? `${part}, ${name.charAt(0).toUpperCase()}${name.slice(1)}` : part;
  });
}
