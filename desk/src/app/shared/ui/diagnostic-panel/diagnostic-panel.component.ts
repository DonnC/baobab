import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { IconComponent } from '../icon/icon.component';
import { OverlayManagerService } from '../dialog/overlay-manager.service';
import { diagnosticText } from '../../../utils/helpers/diagnostic-text.helper';

@Component({
  selector: 'app-diagnostic-panel',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="overflow-hidden rounded-xl border border-border bg-card">
      <header class="flex items-center justify-between gap-3 border-b border-border px-5 py-3">
        <h2 class="text-sm font-semibold">{{ label() }}</h2>
        <div class="flex items-center gap-1">
          @if (content().truncated) { <span class="text-xs text-muted-foreground" title="Display limited to 65,536 characters">Truncated preview</span> }
          <button type="button" (click)="copy()" [attr.aria-label]="'Copy ' + label()" [title]="'Copy ' + label()" class="rounded-md p-2 text-muted-foreground hover:bg-accent"><app-icon name="layers" [size]="14" /></button>
          <button type="button" (click)="expanded.set(!expanded())" [attr.aria-label]="'Expand ' + label()" [attr.aria-expanded]="expanded()" title="Expand or collapse" class="rounded-md p-2 text-muted-foreground hover:bg-accent"><app-icon [name]="expanded() ? 'chevron-up' : 'chevron-down'" [size]="14" /></button>
        </div>
      </header>
      <pre class="overflow-auto whitespace-pre-wrap break-words p-5 font-mono text-xs leading-relaxed" [class.max-h-80]="!expanded()">{{ content().text || 'None recorded' }}</pre>
    </section>`
})
export class DiagnosticPanelComponent {
  readonly label = input.required<string>();
  readonly value = input<unknown>(null);
  readonly expanded = signal(false);
  readonly content = computed(() => diagnosticText(this.value()));
  private readonly overlay = inject(OverlayManagerService);
  async copy() {
    try { await navigator.clipboard.writeText(this.content().text); this.overlay.showSuccess('Copied', this.label() + ' copied.'); }
    catch { this.overlay.showError('Could not copy', 'Select and copy the displayed text.'); }
  }
}
