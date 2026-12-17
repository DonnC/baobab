import { ChangeDetectionStrategy, Component, output } from '@angular/core';

/** Stands in for a part of a page that failed, inside an `@error` block: `(retry)="$reset()"`. */
@Component({
  selector: 'bb-broken-part',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { role: 'alert' },
  styles: `
    :host { display: flex; flex-direction: column; align-items: flex-start; gap: 8px; padding: 16px; font-size: 14px; }
    p { margin: 0; }
    button { padding: 0; border: 0; background: none; color: inherit; font: inherit; font-weight: 500; text-decoration: underline; text-underline-offset: 2px; cursor: pointer; }
  `,
  template: `
    <p>This part stopped working.</p>
    <button type="button" (click)="retry.emit()">Try again</button>
  `
})
export class BbBrokenPart {
  readonly retry = output<void>();
}
