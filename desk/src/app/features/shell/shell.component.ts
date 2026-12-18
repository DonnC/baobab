import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { BbBrokenPart, BbOverlayOutlet } from '@baobab/ui-angular';

import { RecordPasteService } from '../document-view/record-paste.service';
import { SidebarComponent } from './sidebar/sidebar.component';
import { ShellStateService } from './shell-state.service';
import { TopbarComponent } from './topbar/topbar.component';
import { isWorkspaceBuilder } from '../../utils/helpers/workspace-catalog.helper';

@Component({
  selector: 'app-shell',
  imports: [AsyncPipe, RouterOutlet, BbOverlayOutlet, SidebarComponent, TopbarComponent, BbBrokenPart],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(document:paste)': 'records.paste($event)' },
  templateUrl: './shell.component.html'
})
export class ShellComponent {
  protected readonly state = inject(ShellStateService);
  protected readonly records = inject(RecordPasteService);

  constructor() {
    effect(() => {
      this.state.context();
      this.state.connectRealtime();
    });
  }

  protected readonly isBuilder = isWorkspaceBuilder;
}
