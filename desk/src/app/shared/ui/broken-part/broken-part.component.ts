import { ChangeDetectionStrategy, Component, output } from '@angular/core';

/** Stands in for a part of a page that failed, inside an `@error` block: `(retry)="$reset()"`. */
@Component({
  selector: 'app-broken-part',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex flex-col items-start gap-2 p-4 text-sm', role: 'alert' },
  template: `
    <p>This part stopped working.</p>
    <button type="button" class="font-medium underline underline-offset-2" (click)="retry.emit()">Try again</button>
  `
})
export class BrokenPartComponent {
  readonly retry = output<void>();
}
