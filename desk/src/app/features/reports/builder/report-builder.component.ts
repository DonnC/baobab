import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { BbIcon } from '@baobab/ui-angular';
import { ReportAsksComponent } from './report-asks.component';
import { ReportColumnsComponent } from './report-columns.component';
import { ReportConditionsComponent } from './report-conditions.component';
import { ReportDraftStore } from './report-draft.store';
import { ReportFieldsPaneComponent } from './report-fields-pane.component';
import { ReportOrderComponent } from './report-order.component';
import { ReportPreviewComponent } from './report-preview.component';

const PREVIEW_SETTING = 'bb.report-builder.preview';

/**
 * Builds a Query report by choosing, not typing: the document, its fields (and a linked record's) as columns,
 * formulas, totals and grouping, the order, conditions every row meets, and filters people fill in. It writes the
 * same Report record the form does (its Columns JSON and Filters), so the form, the builder and the assistant all
 * edit one definition. Each pane is its own component; they share the draft through ReportDraftStore.
 */
@Component({
  selector: 'bb-report-builder',
  imports: [BbIcon, RouterLink, ReportAsksComponent, ReportColumnsComponent, ReportConditionsComponent, ReportFieldsPaneComponent,
    ReportOrderComponent, ReportPreviewComponent],
  providers: [ReportDraftStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex min-h-0 flex-1 flex-col overflow-hidden bg-background' },
  templateUrl: './report-builder.component.html'
})
export class ReportBuilderComponent {
  protected readonly store = inject(ReportDraftStore);
  private readonly router = inject(Router);
  protected readonly columnsList = 'report-builder-columns';
  protected readonly showPreview = signal(localStorage.getItem(PREVIEW_SETTING) !== 'off');
  protected readonly back = computed(() => this.store.saved() ? ['/desk/app/Report', this.store.saved()] : ['/desk/app/Report']);
  protected readonly canSave = computed(() => !this.store.busy() && this.store.dirty() && !!this.store.documentType() && this.store.columns().length > 0);

  constructor() {
    const name = inject(ActivatedRoute).snapshot.paramMap.get('name') ?? 'new';
    void this.store.open(name === 'new' ? '' : name);
    effect(() => localStorage.setItem(PREVIEW_SETTING, this.showPreview() ? 'on' : 'off'));
  }

  protected rename(title: string): void {
    this.store.title.set(title);
    this.store.dirty.set(true);
  }

  protected async save(): Promise<void> {
    const before = this.store.saved();
    const name = await this.store.save();
    if (!before && name) void this.router.navigate(['/desk/reports', name, 'builder'], { replaceUrl: true });
  }
}
