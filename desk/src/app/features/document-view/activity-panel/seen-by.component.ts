import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, effect, inject, input, signal } from '@angular/core';
import { silentHttpContext } from '../../../core/interceptors/http-context-tokens';

/**
 * "Seen by 14 people this week", for records whose type tracks views. Asks the server for one number when the record
 * opens; the people themselves stay on the server, in the audit trail.
 */
@Component({
  selector: 'app-seen-by',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (people() !== null && people()! >= 0) {
      <p class="border-b border-border px-4 py-2 text-xs text-muted-foreground">
        Seen by {{ people() }} {{ people() === 1 ? 'person' : 'people' }} this week
      </p>
    }
  `
})
export class SeenByComponent {
  private readonly http = inject(HttpClient);
  readonly documentType = input<string | null>(null);
  readonly documentName = input<string | null>(null);
  protected readonly people = signal<number | null>(null);

  constructor() {
    effect(() => {
      const type = this.documentType();
      const name = this.documentName();
      this.people.set(null);
      if (!type || !name) return;
      this.http.get<{ people: number }>(`/api/usage/seen/${encodeURIComponent(type)}/${encodeURIComponent(name)}`,
        { context: silentHttpContext() })
        .subscribe({ next: seen => this.people.set(seen.people), error: () => this.people.set(null) });
    });
  }
}
