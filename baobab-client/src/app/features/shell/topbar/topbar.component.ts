import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, input, output, signal } from '@angular/core';

import { RealtimeMessage, RequestContext } from '../../../data-access/models/baobab-api.models';
import { IconComponent } from '../../../shared/ui/icon/icon.component';

@Component({
  selector: 'app-topbar',
  imports: [DatePipe, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './topbar.component.html'
})
export class TopbarComponent {
  readonly context = input.required<RequestContext>();
  readonly notifications = input<RealtimeMessage[]>([]);
  readonly realtimeState = input<'idle' | 'connecting' | 'connected'>('idle');
  readonly dismissNotification = output<string>();
  readonly toggleSidebar = output<void>();

  protected readonly trayOpen = signal(false);

  protected onToggleSidebar(): void {
    this.toggleSidebar.emit();
  }

  protected toggleTray(): void {
    this.trayOpen.update(current => !current);
  }

  protected dismiss(createdAt: string): void {
    this.dismissNotification.emit(createdAt);
  }
}
