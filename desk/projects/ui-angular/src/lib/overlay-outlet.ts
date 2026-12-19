import { ChangeDetectionStrategy, Component, ElementRef, effect, inject, signal, viewChild } from '@angular/core';

import { BbOverlay } from './overlay.js';

/** Draws the confirmations and messages of `BbOverlay`. Put one in the app's root component. */
@Component({
  selector: 'bb-overlay-outlet',
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: `
    dialog, article { box-sizing: border-box; }
    dialog { position: fixed; inset: 0; margin: auto; width: calc(100% - 2rem); max-width: 384px; padding: 20px; border: 1px solid rgb(var(--bb-border)); border-radius: 12px; background: rgb(var(--bb-card)); color: rgb(var(--bb-foreground)); box-shadow: var(--bb-shadow); }
    dialog::backdrop { background: rgb(2 6 23 / .35); }
    h2 { margin: 0; font-size: 16px; line-height: 24px; font-weight: 600; }
    dialog p { margin: 8px 0 0; font-size: 14px; line-height: 1.6; color: rgb(var(--bb-muted-foreground)); }
    form { display: flex; justify-content: flex-end; gap: 8px; margin-top: 20px; }
    .toasts { position: fixed; top: 16px; right: 16px; z-index: 50; display: flex; flex-direction: column; gap: 12px; width: 320px; max-width: calc(100vw - 32px); pointer-events: none; }
    article { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; padding: 16px; border: 1px solid rgb(var(--bb-border)); border-radius: var(--bb-radius-lg); background: rgb(var(--bb-card)); box-shadow: var(--bb-shadow-sm); font-size: 14px; line-height: 20px; pointer-events: auto; }
    article.error { border-color: rgb(var(--bb-destructive) / .3); }
    article.success { border-color: rgb(var(--bb-brand) / .3); }
    article p { margin: 4px 0 0; color: rgb(var(--bb-muted-foreground)); }
    article .title { margin: 0; font-weight: 600; color: rgb(var(--bb-foreground)); }
    article .support { display: flex; align-items: center; gap: 8px; margin-top: 8px; font: 12px/16px var(--bb-font-mono); }
    .copy { height: auto; padding: 4px 8px; font-size: 12px; }
    .dismiss { padding: 0; border: 0; background: none; color: rgb(var(--bb-muted-foreground)); font-size: 16px; cursor: pointer; }
    .dismiss:hover { color: rgb(var(--bb-foreground)); }
  `,
  template: `
    @if (overlay.confirmState(); as confirmState) {
      <dialog #dialog aria-labelledby="confirm-title" aria-describedby="confirm-message" (close)="overlay.resolveConfirm(dialog.returnValue === 'confirm')">
        <h2 id="confirm-title">{{ confirmState.title }}</h2>
        <p id="confirm-message">{{ confirmState.message }}</p>
        <form method="dialog">
          <button value="" class="bb-btn">Cancel</button>
          <button value="confirm" class="bb-btn bb-btn-danger">Confirm</button>
        </form>
      </dialog>
    }

    <div aria-live="polite" class="toasts">
      @for (toast of overlay.toasts(); track toast.id) {
        <article [class]="toast.tone">
          <div>
            <p class="title">{{ toast.title }}</p>
            <p>{{ toast.message }}</p>
            @if (support(toast); as support) {
              <p class="support">
                <span>{{ support }}</span>
                @if (toast.reference) {
                  <button type="button" class="bb-btn copy" [attr.aria-label]="'Copy ' + support" (click)="copy(support)">{{ copied() === support ? 'Copied' : 'Copy' }}</button>
                }
              </p>
            }
          </div>
          <button type="button" class="dismiss" aria-label="Dismiss" (click)="overlay.dismiss(toast.id)">×</button>
        </article>
      }
    </div>
  `
})
export class BbOverlayOutlet {
  protected readonly overlay = inject(BbOverlay);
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
