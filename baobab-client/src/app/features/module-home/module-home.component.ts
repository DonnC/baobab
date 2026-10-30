import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { combineLatest, map, switchMap } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import {
  APP_ROUTE,
  DESK_ROUTE,
  MODULE_ROUTE
} from '../../utils/constants/routes.const';
import { ModuleHomeFacade } from './module-home.facade';

@Component({
  selector: 'app-module-home',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './module-home.component.html'
})
export class ModuleHomeComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly facade = inject(ModuleHomeFacade);
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);
  private readonly overlay = inject(OverlayManagerService);
  private readonly refreshTick = signal(0);

  protected readonly vm = toSignal(
    combineLatest([
      this.route.paramMap,
      toObservable(this.refreshTick)
    ]).pipe(
      map(([params]) => params.get('appId') ?? 'task'),
      switchMap(appId => this.facade.load(appId))
    ),
    { initialValue: null }
  );

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly moduleRoute = MODULE_ROUTE;
  protected readonly pageTitle = computed(() => this.vm()?.appLabel ?? 'Module');
  protected readonly currentAppId = toSignal(
    this.route.paramMap.pipe(map(p => p.get('appId') ?? '')),
    { initialValue: '' }
  );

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

  protected deleteDocumentDefinition(documentType: string, label: string): void {
    this.overlay.confirm(
      `Delete the ${label} Document definition? This only works when it has no saved records and no other Documents still link to it.`,
      'Delete Document'
    ).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }

      this.http.deleteDocumentDefinition(documentType).subscribe({
        next: () => {
          this.cache.invalidate(documentType);
          this.overlay.showSuccess('Document Deleted', `${label} was removed from this module.`);
          this.refreshTick.update(value => value + 1);
        }
      });
    });
  }
}
