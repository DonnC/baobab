import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { RequestContextService } from '../../core/auth/request-context.service';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import {
  DESK_ROUTE,
  MODULE_ROUTE
} from '../../utils/constants/routes.const';
import { ShellStateService } from '../shell/shell-state.service';

@Component({
  selector: 'app-dev-home',
  imports: [AsyncPipe, RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dev-home.component.html'
})
export class DevHomeComponent {
  protected readonly state = inject(ShellStateService);
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly moduleRoute = MODULE_ROUTE;
  private readonly actor = inject(RequestContextService).actor;

  protected readonly query = signal('');

  protected matching<T extends { appLabel: string; appId: string; description?: string }>(sections: T[]): T[] {
    const query = this.query().trim().toLowerCase();
    return query
      ? sections.filter(section => `${section.appLabel} ${section.appId} ${section.description ?? ''}`.toLowerCase().includes(query))
      : sections;
  }

  protected readonly greeting = computed(() => {
    const hour = new Date().getHours();
    const part = hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening';
    const name = this.actor().split('@')[0].split(/[._-]/)[0];
    return name ? `${part}, ${name.charAt(0).toUpperCase()}${name.slice(1)}` : part;
  });

  protected accentClasses(accent: string): string {
    return {
      emerald: 'bg-[#effcf5] text-[#0c9b68] border-[#90e7bc]',
      blue: 'bg-[#eff5ff] text-[#3d73ff] border-[#b9d0ff]',
      amber: 'bg-[#fff8e7] text-[#c98512] border-[#ffd56f]',
      violet: 'bg-[#f5efff] text-[#7c3bff] border-[#d2c1ff]',
      cyan: 'bg-[#effbff] text-[#1097c7] border-[#96e7ff]',
      rose: 'bg-[#fff1f4] text-[#ed4666] border-[#ffc2cf]',
      slate: 'bg-[#f7faff] text-[#647aa3] border-[#d7e1f1]'
    }[accent] ?? 'bg-[#f7faff] text-[#647aa3] border-[#d7e1f1]';
  }
}
