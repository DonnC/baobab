import { afterNextRender, ChangeDetectionStrategy, Component, ElementRef, inject, input, output, signal, viewChild } from '@angular/core';
import { Clipboard } from '@angular/cdk/clipboard';
import { IconComponent } from '../../shared/ui/icon/icon.component';


@Component({
  selector: 'app-api-secret-dialog', imports: [IconComponent], changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dialog #dialog aria-labelledby="api-secret-title" aria-describedby="api-secret-warning"
      (close)="closed.emit()" class="fixed inset-0 m-auto w-[calc(100%_-_2rem)] max-w-lg rounded-xl border border-border bg-card p-0 text-foreground shadow-xl backdrop:bg-slate-950/40">
      <header class="flex items-center justify-between gap-4 border-b border-border px-6 py-4"><h2 id="api-secret-title" class="text-lg font-semibold">New API secret</h2><button type="button" aria-label="Close API secret" (click)="dismiss()" class="rounded-md p-2 hover:bg-accent"><app-icon name="x" [size]="16" /></button></header>
      <div class="space-y-5 p-6">
        <p class="break-all text-sm text-muted-foreground">{{ email() }}</p>
        <p id="api-secret-warning" class="rounded-lg border border-brand/30 bg-brand/5 p-3 text-sm">Saved. Copy the secret before closing. It will not be shown again.</p>
        <section><div class="mb-2 flex items-center justify-between"><h3 class="text-xs font-medium text-muted-foreground">API secret</h3><button type="button" autofocus aria-label="Copy API secret" title="Copy API secret" (click)="copy()" class="rounded-md p-2 text-brand hover:bg-accent"><app-icon [name]="copied() ? 'check' : 'copy'" [size]="16" /></button></div><code class="block select-all break-all rounded-lg border border-border bg-muted/30 p-3 text-sm">{{ secret() }}</code></section>
        <p role="status" aria-live="polite" class="text-xs" [class.text-destructive]="error()">{{ error() || (copied() ? 'Copied to clipboard.' : '') }}</p>
      </div>
      <footer class="flex justify-end border-t border-border px-6 py-4"><button type="button" (click)="dismiss()" class="rounded-lg bg-brand px-4 py-2 text-sm font-medium text-white">Done</button></footer>
    </dialog>`
})
export class ApiSecretDialogComponent {
  readonly secret = input.required<string>();
  readonly email = input('');
  readonly closed = output<void>();
  readonly copied = signal(false);
  readonly error = signal('');
  private readonly clipboard = inject(Clipboard);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');
  constructor() { afterNextRender(() => this.dialog().nativeElement.showModal()); }
  dismiss() { this.dialog().nativeElement.close(); }
  async copy() {
    try {
      if (navigator.clipboard?.writeText) await navigator.clipboard.writeText(this.secret());
      else if (!this.clipboard.copy(this.secret())) { this.copied.set(false); this.error.set('Could not copy. Select the value and copy it manually.'); return; }
      this.copied.set(true); this.error.set('');
    } catch {
      this.copied.set(false); this.error.set('Could not copy. Select the value and copy it manually.');
    }
  }
}
