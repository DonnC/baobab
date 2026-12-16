import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';

import { BrokenPartComponent } from '../../shared/ui/broken-part/broken-part.component';
import { OverlayOutletComponent } from '../../shared/ui/dialog/overlay-outlet.component';
import { SidebarComponent } from './sidebar/sidebar.component';
import { ShellStateService } from './shell-state.service';
import { TopbarComponent } from './topbar/topbar.component';
import { isWorkspaceBuilder } from '../../utils/helpers/workspace-catalog.helper';

@Component({
  selector: 'app-shell',
  imports: [AsyncPipe, RouterOutlet, OverlayOutletComponent, SidebarComponent, TopbarComponent, BrokenPartComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './shell.component.html'
})
export class ShellComponent {
  protected readonly state = inject(ShellStateService);

  constructor() {
    effect(() => {
      this.state.context();
      this.state.connectRealtime();
    });
  }

  protected readonly isBuilder = isWorkspaceBuilder;
}
