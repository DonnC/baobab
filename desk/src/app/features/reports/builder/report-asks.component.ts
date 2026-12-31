import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';
import { OPERATORS } from './report-model';
import { ReportDraftStore } from './report-draft.store';

/** Filters people fill in when the report opens, added with the filter icon next to a field. */
@Component({
  selector: 'bb-report-asks',
  imports: [BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'block' },
  template: `
    <h2 class="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Filters people fill in</h2>
    <p class="mt-0.5 text-xs text-muted-foreground">Asked when the report opens. A default such as &#64;today-30 or &#64;me fills one in.</p>
    <div class="mt-2 space-y-2">
      @for (ask of store.draft().asks; track $index; let i = $index) {
        <div class="flex flex-wrap items-center gap-2 rounded-md border border-border bg-card px-3 py-2 text-xs">
          <input class="bb-input h-8 w-40" aria-label="Label" [value]="ask.label" (input)="store.editAsk(i, { label: $any($event.target).value })">
          <span class="font-mono text-[11px] text-muted-foreground">{{ ask.field }}</span>
          <select class="bb-select h-8 w-44" aria-label="Operator" (change)="store.editAsk(i, { operator: $any($event.target).value })">
            @for (op of operators; track op.value) { @if (op.value !== 'is') { <option [value]="op.value" [selected]="op.value === ask.operator">{{ op.label }}</option> } }
          </select>
          <input class="bb-input h-8 w-32" aria-label="Default" placeholder="Default" [value]="ask.default" (input)="store.editAsk(i, { default: $any($event.target).value })">
          <label class="flex items-center gap-1"><input type="checkbox" [checked]="ask.required" (change)="store.editAsk(i, { required: $any($event.target).checked })"> Required</label>
          <button type="button" class="ml-auto text-muted-foreground hover:text-destructive" (click)="store.removeAsk(i)" title="Remove" aria-label="Remove">
            <bb-icon name="trash" [size]="14"></bb-icon>
          </button>
        </div>
      } @empty {
        <p class="text-xs text-muted-foreground">None. Add one with the filter icon next to a field.</p>
      }
    </div>
  `
})
export class ReportAsksComponent {
  protected readonly store = inject(ReportDraftStore);
  protected readonly operators = OPERATORS;
}
