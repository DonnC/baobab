import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { ReportDraftStore } from './report-draft.store';

/** Which column the rows are sorted by, and which way. Without one, the newest records come first. */
@Component({
  selector: 'bb-report-order',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'block' },
  template: `
    <h2 class="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Order</h2>
    <div class="mt-2 flex items-center gap-2 text-xs">
      <select class="bb-select h-8 w-56" aria-label="Order by"
        (change)="store.setOrder($any($event.target).value, order()?.descending ?? false)">
        <option value="">Newest first</option>
        @for (column of store.columns(); track column.id) { <option [value]="column.id" [selected]="column.id === order()?.column">{{ column.label }}</option> }
      </select>
      @if (order(); as current) {
        <select class="bb-select h-8 w-40" aria-label="Direction"
          (change)="store.setOrder(current.column, $any($event.target).value === 'desc')">
          <option value="asc" [selected]="!current.descending">Lowest / A first</option><option value="desc" [selected]="current.descending">Highest / Z first</option>
        </select>
      }
    </div>
  `
})
export class ReportOrderComponent {
  protected readonly store = inject(ReportDraftStore);
  protected readonly order = computed(() => this.store.draft().order);
}
