import { CdkDrag, CdkDragDrop, CdkDragHandle, CdkDragPlaceholder, CdkDropList } from '@angular/cdk/drag-drop';
import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';
import { FieldDrag } from './report-field-row.component';
import { DATE_PARTS, DATES, ReportColumn, totalsFor } from './report-model';
import { ReportDraftStore } from './report-draft.store';
import { ReportFormulaComponent } from './report-formula.component';

/**
 * The report's columns, in order. Fields dropped from the fields pane land where they are dropped; a column is
 * dragged by its handle to move it. A column with a total makes the report a summary, grouped by the columns ticked
 * under Group by.
 */
@Component({
  selector: 'bb-report-columns',
  imports: [BbIcon, CdkDrag, CdkDragHandle, CdkDragPlaceholder, CdkDropList, ReportFormulaComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'block' },
  templateUrl: './report-columns.component.html'
})
export class ReportColumnsComponent {
  protected readonly store = inject(ReportDraftStore);
  /** This list's id, which the fields pane drops onto. */
  readonly listId = input.required<string>();
  protected readonly parts = DATE_PARTS;
  protected readonly totals = totalsFor;
  protected readonly grouped = computed(() => this.store.columns().filter(column => !column.aggregate && column.group).map(column => column.label.toLowerCase()));

  protected dropped(event: CdkDragDrop<unknown>): void {
    if (event.previousContainer === event.container) {
      this.store.moveColumn(event.previousIndex, event.currentIndex);
      return;
    }
    const item = event.item.data as FieldDrag | undefined;
    if (item?.field) this.store.addColumn(item.path, item.field, item.parent, event.currentIndex);
  }

  protected isDate(column: ReportColumn): boolean {
    return DATES.includes(column.fieldtype);
  }

  protected reads(column: ReportColumn): string {
    if (column.aggregate === 'count' && !column.expression) return 'number of records';
    return column.part ? `${column.part}(${column.expression})` : column.expression;
  }
}
