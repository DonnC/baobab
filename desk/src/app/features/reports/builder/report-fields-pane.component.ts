import { CdkDrag, CdkDropList } from '@angular/cdk/drag-drop';
import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { ResizablePanelDirective } from '../../../shared/ui/resizable/resizable-panel.directive';
import { FieldDrag, ReportFieldRowComponent } from './report-field-row.component';
import { ReportField } from './report-model';
import { ReportDraftStore } from './report-draft.store';

/**
 * The fields of the chosen document, and of a linked document once its Link is opened. A field is dragged onto the
 * columns or clicked to add it at the end; the filter icon lets people filter by it. Only fields the person may
 * read are listed: the server leaves the rest out.
 */
@Component({
  selector: 'bb-report-fields-pane',
  imports: [CdkDrag, CdkDropList, ReportFieldRowComponent, ResizablePanelDirective],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './report-fields-pane.component.html'
})
export class ReportFieldsPaneComponent {
  protected readonly store = inject(ReportDraftStore);
  /** The id of the column list fields are dropped on. */
  readonly columnsList = input.required<string>();
  protected readonly find = signal('');
  protected readonly never = () => false;
  protected readonly shown = computed(() => {
    const text = this.find().trim().toLowerCase();
    const fields = this.store.fields();
    return text ? fields.filter(field => field.label.toLowerCase().includes(text) || field.fieldname.includes(text)) : fields;
  });

  protected async choose(type: string): Promise<void> {
    if (type === this.store.documentType()) return;
    if (this.store.columns().length && !confirm('Start again with another document? The columns, conditions and filters are cleared.')) return;
    await this.store.chooseDocument(type);
  }

  protected drag(field: ReportField, parent?: ReportField): FieldDrag {
    return parent ? { path: `${parent.fieldname}.${field.fieldname}`, field, parent: parent.label } : { path: field.fieldname, field };
  }
}
