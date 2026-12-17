import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { catchError, map, of, switchMap } from 'rxjs';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';

/** What the database still lacks of this design, such as a unique field whose records share a value. */
@Component({
  selector: 'app-schema-notice',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (differences().length) {
      <div role="status" class="mb-4 rounded-lg border border-warning/40 bg-warning-muted/40 px-4 py-3 text-xs text-foreground">
        <p class="font-semibold">The database does not match this form yet</p>
        <ul class="mt-1 space-y-0.5">
          @for (item of differences(); track $index) { <li>@if (item.field) { <b>{{ labels()[item.field] || item.field }}</b>: }{{ item.detail }}.</li> }
        </ul>
        <p class="mt-1">Once fixed, save this form again.</p>
      </div>
    }
  `
})
export class SchemaNoticeComponent {
  private readonly http = inject(BaobabHttpService);
  readonly document = input.required<string>();
  readonly labels = input<Record<string, string>>({});
  /** Changes when the form was saved, to look again. */
  readonly saves = input(0);

  protected readonly differences = toSignal(toObservable(computed(() => ({ document: this.document(), saves: this.saves() }))).pipe(
    switchMap(({ document }) => this.http.getSchemaDifferences(document).pipe(
      map(result => result.differences.filter(item => item.needs_action)),
      catchError(() => of([]))
    ))
  ), { initialValue: [] });
}
