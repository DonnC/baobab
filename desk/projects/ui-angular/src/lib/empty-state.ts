import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

/** Says that a list or page has nothing to show, and what to do about it. */
@Component({
  selector: 'bb-empty-state',
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: `
    div { box-sizing: border-box; padding: 32px; border: 1px dashed rgb(var(--bb-border)); border-radius: var(--bb-radius-lg); background: rgb(var(--bb-card)); text-align: center; }
    h2 { margin: 0; font-size: 18px; line-height: 28px; font-weight: 600; color: rgb(var(--bb-foreground)); }
    p { margin: 8px 0 0; font-size: 14px; line-height: 20px; color: rgb(var(--bb-muted-foreground)); }
    button { margin-top: 16px; }
  `,
  template: `
    <div>
      <h2>{{ title() }}</h2>
      <p>{{ message() }}</p>
      @if (action(); as label) {
        <button type="button" class="bb-btn" (click)="acted.emit()">{{ label }}</button>
      }
    </div>
  `
})
export class BbEmptyState {
  readonly title = input.required<string>();
  readonly message = input.required<string>();
  /** A button under the message, such as Retry; none when empty. */
  readonly action = input('');
  readonly acted = output<void>();
}
