import { ChangeDetectionStrategy, Component, inject } from '@angular/core';

import { OverlayManagerService } from './overlay-manager.service';

@Component({
  selector: 'app-overlay-outlet',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="pointer-events-none fixed right-4 top-4 z-50 flex w-80 flex-col gap-3">
      @for (toast of overlay.toasts(); track toast.id) {
        <article
          class="pointer-events-auto rounded-lg border bg-white p-4 shadow-sm"
          [class.border-rose-200]="toast.tone === 'error'"
          [class.border-emerald-200]="toast.tone === 'success'"
          [class.border-slate-200]="toast.tone === 'info'">
          <div class="flex items-start justify-between gap-3">
            <div>
              <p class="text-sm font-semibold text-slate-900">{{ toast.title }}</p>
              <p class="mt-1 text-sm text-slate-600">{{ toast.message }}</p>
            </div>
            <button
              type="button"
              class="text-slate-400 transition hover:text-slate-700"
              (click)="overlay.dismiss(toast.id)">
              ×
            </button>
          </div>
        </article>
      }
    </div>
  `
})
export class OverlayOutletComponent {
  protected readonly overlay = inject(OverlayManagerService);
}
