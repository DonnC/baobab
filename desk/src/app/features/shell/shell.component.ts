import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { BbBrokenPart, BbOverlay, BbOverlayOutlet } from '@baobab/ui-angular';
import { CONFIRMED_FLAG } from '../../core/auth/identity-confirmation';

import { RecordPasteService } from '../document-view/record-paste.service';
import { SidebarComponent } from './sidebar/sidebar.component';
import { ShellStateService } from './shell-state.service';
import { TopbarComponent } from './topbar/topbar.component';
import { NoticeBannerComponent } from './notice-banner.component';
import { NoticePopupComponent } from './notice-popup.component';
import { WorkspaceSettingsService } from '../../core/settings/workspace-settings.service';
import { isWorkspaceBuilder } from '../../utils/helpers/workspace-catalog.helper';

@Component({
  selector: 'app-shell',
  imports: [AsyncPipe, RouterOutlet, BbOverlayOutlet, SidebarComponent, TopbarComponent, BbBrokenPart, NoticeBannerComponent, NoticePopupComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(document:paste)': 'records.paste($event)' },
  templateUrl: './shell.component.html'
})
export class ShellComponent {
  protected readonly state = inject(ShellStateService);
  protected readonly records = inject(RecordPasteService);

  private readonly overlay = inject(BbOverlay);
  private readonly settings = inject(WorkspaceSettingsService);

  constructor() {
    // Back from the confirmation page: the change it was asked for is done again by the person, not replayed.
    if (sessionStorage.getItem(CONFIRMED_FLAG)) {
      sessionStorage.removeItem(CONFIRMED_FLAG);
      this.overlay.showInfo('Confirmed', 'Do it again to finish.');
    }
    effect(() => {
      this.state.context();
      this.state.connectRealtime();
      // Each workspace has its own System Settings: dates, numbers, the announcement and maintenance.
      void this.settings.load();
    });
  }

  protected readonly isBuilder = isWorkspaceBuilder;
}
