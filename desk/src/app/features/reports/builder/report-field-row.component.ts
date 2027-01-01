import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';
import { ReportField } from './report-model';
import { ReportDraftStore } from './report-draft.store';

/** What a field carries while it is dragged onto the columns. */
export interface FieldDrag {
  path: string;
  field: ReportField;
  parent?: string;
}

/** One field in the fields pane: opens a Link's fields, adds the field as a column, or as a filter people fill in. */
@Component({
  selector: 'bb-report-field-row',
  imports: [BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'group flex cursor-grab items-center gap-1 py-1 pr-2 hover:bg-accent', '[class.pl-2]': '!nested()', '[class.pl-8]': 'nested()' },
  template: `
    @if (!nested() && item().field.fieldtype === 'Link' && item().field.options) {
      <button type="button" class="flex h-5 w-5 items-center justify-center text-muted-foreground" (click)="store.toggleLinked(item().field)"
        [title]="'Fields of ' + item().field.label" [attr.aria-label]="'Fields of ' + item().field.label" [attr.aria-expanded]="open()">
        <bb-icon [name]="open() ? 'chevron-down' : 'chevron-right'" [size]="12"></bb-icon>
      </button>
    } @else if (!nested()) { <span class="w-5"></span> }
    <button type="button" class="min-w-0 flex-1 truncate text-left text-foreground" (click)="store.addColumn(item().path, item().field, item().parent)"
      [title]="'Add ' + (item().parent ? item().parent + ' › ' : '') + item().field.label + ' as a column'">
      {{ item().field.label }} <span class="text-[10px] text-muted-foreground">{{ item().field.fieldtype }}</span>
    </button>
    <button type="button" class="hidden h-5 w-5 items-center justify-center text-muted-foreground hover:text-foreground group-hover:flex"
      (click)="store.addAsk(item().path, item().field, item().parent)" title="Let people filter by it" aria-label="Let people filter by it">
      <bb-icon name="filter" [size]="12"></bb-icon>
    </button>
  `
})
export class ReportFieldRowComponent {
  protected readonly store = inject(ReportDraftStore);
  readonly item = input.required<FieldDrag>();
  readonly nested = input(false);

  protected open(): boolean {
    return !!this.store.linked()[this.item().field.fieldname];
  }
}
