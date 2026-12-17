import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** A page's title, with an optional line under it. Its content is the page's buttons, on the right. */
@Component({
  selector: 'bb-page-header',
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: `
    :host { display: flex; flex-wrap: wrap; align-items: flex-start; justify-content: space-between; gap: 12px 24px; }
    h1 { margin: 0; font-size: 20px; line-height: 28px; font-weight: 600; letter-spacing: -.01em; color: rgb(var(--bb-foreground)); }
    p { margin: 4px 0 0; font-size: 14px; line-height: 20px; color: rgb(var(--bb-muted-foreground)); }
    .actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
  `,
  template: `
    <div>
      <h1>{{ title() }}</h1>
      @if (description(); as text) { <p>{{ text }}</p> }
    </div>
    <div class="actions"><ng-content /></div>
  `
})
export class BbPageHeader {
  readonly title = input.required<string>();
  readonly description = input('');
}
