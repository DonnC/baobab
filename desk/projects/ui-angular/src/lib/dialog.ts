import { ChangeDetectionStrategy, Component, ElementRef, afterNextRender, input, output, viewChild } from '@angular/core';

import { BbIcon } from './icon.js';

let nextId = 0;

/**
 * A window over the page, open for as long as it is in the template: `@if (open()) { <bb-dialog (closed)="open.set(false)"> }`.
 * Escape, the close button and `close()` end it; with `[closable]="false"` only `close()` does, for a window that
 * needs an answer. Content marked `bbDialogActions` goes in the footer. For a form, put
 * the dialog inside the `<form>` so its submit button can be in the footer.
 */
@Component({
  selector: 'bb-dialog',
  imports: [BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: `
    dialog { box-sizing: border-box; position: fixed; inset: 0; margin: auto; width: calc(100% - 2rem); max-height: calc(100dvh - 2rem); padding: 0; overflow: hidden; border: 1px solid rgb(var(--bb-border)); border-radius: 12px; background: rgb(var(--bb-card)); color: rgb(var(--bb-foreground)); box-shadow: var(--bb-shadow); }
    dialog[open] { display: flex; flex-direction: column; }
    dialog::backdrop { background: rgb(2 6 23 / .4); }
    .sm { max-width: 448px; }
    .md { max-width: 512px; }
    .lg { max-width: 720px; }
    header { display: flex; align-items: center; justify-content: space-between; gap: 16px; padding: 16px 24px; border-bottom: 1px solid rgb(var(--bb-border)); }
    h2 { margin: 0; font-size: 18px; line-height: 28px; font-weight: 600; }
    .body { flex: 1; min-height: 0; overflow-y: auto; padding: 24px; }
    footer { display: flex; justify-content: flex-end; gap: 8px; padding: 16px 24px; border-top: 1px solid rgb(var(--bb-border)); }
    footer:empty { display: none; }
  `,
  template: `
    <dialog #dialog [class]="size()" [attr.aria-labelledby]="titleId" (close)="closed.emit()" (cancel)="closable() || $event.preventDefault()">
      <header>
        <h2 [id]="titleId">{{ title() }}</h2>
        @if (closable()) {
          <button type="button" class="bb-btn bb-btn-ghost bb-btn-icon" aria-label="Close" title="Close" (click)="close()"><bb-icon name="x" [size]="16" /></button>
        }
      </header>
      <div class="body"><ng-content /></div>
      <footer><ng-content select="[bbDialogActions]" /></footer>
    </dialog>
  `
})
export class BbDialog {
  readonly title = input.required<string>();
  readonly size = input<'sm' | 'md' | 'lg'>('md');
  /** False hides the close button and ignores Escape: the window ends only through its own buttons. */
  readonly closable = input(true);
  readonly closed = output<void>();
  protected readonly titleId = `bb-dialog-${++nextId}`;
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  constructor() {
    afterNextRender(() => this.dialog().nativeElement.showModal());
  }

  close(): void {
    this.dialog().nativeElement.close();
  }
}
