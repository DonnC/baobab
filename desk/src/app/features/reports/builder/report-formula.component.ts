import { ChangeDetectionStrategy, Component, ElementRef, computed, inject, input, output, signal, viewChild } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';
import { FORMULA_FUNCTIONS } from './report-model';
import { ReportDraftStore } from './report-draft.store';

/**
 * A formula column's editor: the formula itself, with a field or a function inserted where the cursor is. The
 * server checks the formula; a mistake shows in the preview, so nothing here guesses at the grammar.
 */
@Component({
  selector: 'bb-report-formula',
  imports: [BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex flex-col gap-1' },
  template: `
    <span class="flex items-center gap-1">
      <input #box class="bb-input h-8 min-w-0 flex-1 font-mono text-[11px]" aria-label="Formula" placeholder="hours * rate"
        [value]="value()" (change)="changed.emit($any($event.target).value.trim())">
      <button type="button" class="bb-btn h-8 px-2" [class.bg-accent]="open()" [attr.aria-expanded]="open()" (click)="open.set(!open())"
        title="Insert a field or function" aria-label="Insert a field or function"><bb-icon name="plus" [size]="14"></bb-icon></button>
    </span>
    @if (open()) {
      <div class="flex flex-wrap items-center gap-1 rounded-md border border-border bg-background p-2">
        <select class="bb-select h-7 w-44 text-[11px]" aria-label="Insert a field" (change)="insert($any($event.target).value); $any($event.target).value = ''">
          <option value="">Insert a field…</option>
          @for (field of fields(); track field.path) { <option [value]="field.path">{{ field.label }}</option> }
        </select>
        @for (fn of functions; track fn.name) {
          <button type="button" class="rounded border border-border px-1.5 py-0.5 font-mono text-[11px] hover:bg-accent" [title]="fn.hint" (click)="insert(fn.insert)">{{ fn.name }}</button>
        }
        <span class="w-full text-[11px] text-muted-foreground">Also <code>+ - * /</code>, <code>= != &lt; &gt;</code>, <code>and</code>, <code>or</code>, <code>not</code>, and text in quotes.</span>
      </div>
    }
  `
})
export class ReportFormulaComponent {
  private readonly store = inject(ReportDraftStore);
  readonly value = input('');
  readonly changed = output<string>();
  protected readonly open = signal(false);
  protected readonly functions = FORMULA_FUNCTIONS;
  private readonly box = viewChild.required<ElementRef<HTMLInputElement>>('box');

  /** The document's fields, and the fields of linked documents opened in the fields pane. */
  protected readonly fields = computed(() => {
    const own = this.store.fields().map(field => ({ path: field.fieldname, label: field.label }));
    const linked = Object.entries(this.store.linked()).flatMap(([link, fields]) => {
      const parent = this.store.field(link)?.label ?? link;
      return fields.map(field => ({ path: `${link}.${field.fieldname}`, label: `${parent} › ${field.label}` }));
    });
    return [...own, ...linked];
  });

  protected insert(text: string): void {
    if (!text) return;
    const box = this.box().nativeElement;
    const start = box.selectionStart ?? box.value.length;
    const end = box.selectionEnd ?? start;
    box.value = box.value.slice(0, start) + text + box.value.slice(end);
    box.focus();
    box.setSelectionRange(start + text.length, start + text.length);
    this.changed.emit(box.value.trim());
  }
}
