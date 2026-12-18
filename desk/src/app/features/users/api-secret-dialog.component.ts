import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { Clipboard } from '@angular/cdk/clipboard';
import { BbDialog, BbIcon } from '@baobab/ui-angular';


@Component({
  selector: 'app-api-secret-dialog', imports: [BbDialog, BbIcon], changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bb-dialog #dialog title="New API secret" (closed)="closed.emit()">
      <div class="space-y-5">
        <p class="break-all text-sm text-muted-foreground">{{ email() }}</p>
        <p class="rounded-lg border border-brand/30 bg-brand/5 p-3 text-sm">Saved. Copy the secret before closing. It will not be shown again.</p>
        <section><div class="mb-2 flex items-center justify-between"><h3 class="text-xs font-medium text-muted-foreground">API secret</h3><button type="button" autofocus aria-label="Copy API secret" title="Copy API secret" (click)="copy()" class="rounded-md p-2 text-brand hover:bg-accent"><bb-icon [name]="copied() ? 'check' : 'copy'" [size]="16" /></button></div><code class="block select-all break-all rounded-lg border border-border bg-muted/30 p-3 text-sm">{{ secret() }}</code></section>
        <p role="status" aria-live="polite" class="text-xs" [class.text-destructive]="error()">{{ error() || (copied() ? 'Copied to clipboard.' : '') }}</p>
      </div>
      <button type="button" bbDialogActions (click)="dialog.close()" class="bb-btn bb-btn-primary">Done</button>
    </bb-dialog>`
})
export class ApiSecretDialogComponent {
  readonly secret = input.required<string>();
  readonly email = input('');
  readonly closed = output<void>();
  readonly copied = signal(false);
  readonly error = signal('');
  private readonly clipboard = inject(Clipboard);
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
