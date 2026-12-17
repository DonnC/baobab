import { ChangeDetectionStrategy, Component, ElementRef, effect, inject, signal, viewChild } from '@angular/core';

import { OverlayManagerService } from './overlay-manager.service';

@Component({
  selector: 'app-overlay-outlet',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (overlay.confirmState(); as confirmState) {
      <dialog #dialog aria-labelledby="confirm-title" aria-describedby="confirm-message" (close)="overlay.resolveConfirm(dialog.returnValue === 'confirm')"
        class="fixed inset-0 m-auto w-[calc(100%_-_2rem)] max-w-sm rounded-xl border border-border bg-card p-5 text-foreground shadow-xl backdrop:bg-slate-950/35">
        <h2 id="confirm-title" class="text-base font-semibold">{{ confirmState.title }}</h2>
        <p id="confirm-message" class="mt-2 text-sm leading-relaxed text-muted-foreground">{{ confirmState.message }}</p>
        <form method="dialog" class="mt-5 flex items-center justify-end gap-2">
          <button value="" class="rounded-md border border-border px-3 py-2 text-xs font-medium transition-colors hover:bg-accent">Cancel</button>
          <button value="confirm" class="rounded-md bg-rose-600 px-3 py-2 text-xs font-semibold text-white transition-colors hover:bg-rose-700">Confirm</button>
        </form>
      </dialog>
    }

    <div aria-live="polite" class="pointer-events-none fixed right-4 top-4 z-50 flex w-80 flex-col gap-3">
      @for (toast of overlay.toasts(); track toast.id) {
        <article
          class="pointer-events-auto rounded-lg border bg-card p-4 shadow-xs"
          [class.border-destructive/30]="toast.tone === 'error'"
          [class.border-brand/30]="toast.tone === 'success'"
          [class.border-border]="toast.tone === 'info'">
          <div class="flex items-start justify-between gap-3">
            <div>
              <p class="text-sm font-semibold text-foreground">{{ toast.title }}</p>
              <p class="mt-1 text-sm text-muted-foreground">{{ toast.message }}</p>
              @if (support(toast); as support) {
                <p class="mt-2 flex items-center gap-2 font-mono text-xs text-muted-foreground">
                  <span>{{ support }}</span>
                  @if (toast.reference) {
                    <button type="button" [attr.aria-label]="'Copy ' + support" (click)="copy(support)"
                      class="rounded-md border border-border px-2 py-0.5 font-sans text-foreground hover:bg-accent">{{ copied() === support ? 'Copied' : 'Copy' }}</button>
                  }
                </p>
              }
            </div>
            <button
              type="button"
              aria-label="Dismiss"
              class="text-muted-foreground transition hover:text-slate-700"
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
  protected readonly copied = signal('');
  private readonly dialog = viewChild<ElementRef<HTMLDialogElement>>('dialog');

  constructor() {
    effect(() => this.dialog()?.nativeElement.showModal());
  }

  /** What to tell support: the code, and for an error people cannot fix its reference. */
  protected support(toast: { code?: string; reference?: string }): string {
    return [toast.code, toast.reference].filter(Boolean).join(' · ');
  }

  protected async copy(reference: string): Promise<void> {
    try {
      await navigator.clipboard.writeText(reference);
      this.copied.set(reference);
      setTimeout(() => this.copied.set(''), 1500);
    } catch {
      // It stays on screen to select.
    }
  }
}
