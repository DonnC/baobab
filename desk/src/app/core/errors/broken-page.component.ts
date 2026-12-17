import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { BbEmptyState } from '@baobab/ui-angular';


/** Shown in place of a page that failed. */
@Component({
  selector: 'app-broken-page',
  imports: [BbEmptyState],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'block flex-1 overflow-y-auto p-8', role: 'alert' },
  template: `
    <bb-empty-state title="This page stopped working" message="Reload to try again."
      action="Reload" (acted)="reload()"></bb-empty-state>
  `
})
export class BrokenPageComponent {
  private readonly document = inject(DOCUMENT);

  protected reload(): void {
    this.document.location.reload();
  }
}
