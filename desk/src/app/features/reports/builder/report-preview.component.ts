import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';
import { firstValueFrom } from 'rxjs';
import { silentHttpContext } from '../../../core/interceptors/http-context-tokens';
import { ResizablePanelDirective } from '../../../shared/ui/resizable/resizable-panel.directive';
import { ReportDraftStore } from './report-draft.store';

const PREVIEW_ROWS = 20;
const WAIT_MS = 700;

/**
 * The first rows of the report as it stands, read as the saved report would be: Link titles, totals, the person's
 * own access. It reruns a moment after the columns, order or conditions change, but not while a heading is typed.
 * A newer run replaces an older one that answers late.
 */
@Component({
  selector: 'bb-report-preview',
  imports: [BbIcon, ResizablePanelDirective],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './report-preview.component.html'
})
export class ReportPreviewComponent {
  private readonly http = inject(HttpClient);
  protected readonly store = inject(ReportDraftStore);
  protected readonly rowsShown = PREVIEW_ROWS;
  protected readonly rows = signal<Array<Record<string, unknown>>>([]);
  protected readonly running = signal(false);
  protected readonly problem = signal('');
  /** The rows' keys, in column order: the names the saved report gives them. */
  protected readonly keys = computed(() => ((this.store.query()['columns'] ?? []) as Array<Record<string, unknown>>)
    .map(column => String(column['as'] ?? column['expression'] ?? '')));
  /** What the rows depend on: headings only matter for totals' names. */
  private readonly spec = computed(() => JSON.stringify({ type: this.store.documentType(), query: this.store.query() }));
  private timer: ReturnType<typeof setTimeout> | undefined;
  private run = 0;

  constructor() {
    effect(() => {
      this.spec();
      untracked(() => {
        clearTimeout(this.timer);
        this.timer = setTimeout(() => void this.refresh(), WAIT_MS);
      });
    });
    inject(DestroyRef).onDestroy(() => clearTimeout(this.timer));
  }

  async refresh(): Promise<void> {
    const mine = ++this.run;
    if (!this.store.documentType() || !this.store.columns().length) { this.rows.set([]); this.problem.set(''); return; }
    this.running.set(true);
    try {
      const answer = await firstValueFrom(this.http.post<{ rows?: Array<Record<string, unknown>> }>('/api/reports/preview',
        { document_type: this.store.documentType(), query: this.store.query(), limit: PREVIEW_ROWS },
        // The pane shows what went wrong, so no toast as well.
        { context: silentHttpContext() }));
      if (mine !== this.run) return;
      this.rows.set(answer?.rows ?? []);
      this.problem.set('');
    } catch (error) {
      if (mine !== this.run) return;
      this.rows.set([]);
      this.problem.set((error as { error?: { detail?: string } })?.error?.detail ?? 'The preview could not run.');
    } finally {
      if (mine === this.run) this.running.set(false);
    }
  }

  protected show(value: unknown): string {
    if (value === null || value === undefined) return '';
    if (typeof value === 'number') return Number.isInteger(value) ? value.toLocaleString() : value.toLocaleString(undefined, { maximumFractionDigits: 2 });
    if (typeof value === 'boolean') return value ? 'Yes' : 'No';
    return String(value);
  }

  protected isNumber(value: unknown): boolean {
    return typeof value === 'number';
  }
}
