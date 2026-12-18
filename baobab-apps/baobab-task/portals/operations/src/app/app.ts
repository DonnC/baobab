import { ChangeDetectionStrategy, Component } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { BbOverlayOutlet } from '@baobab/ui-angular';

/** The router draws the pages; the overlay outlet shows short messages over them. */
@Component({
  selector: 'app-root',
  imports: [RouterOutlet, BbOverlayOutlet],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<router-outlet /><bb-overlay-outlet />`,
})
export class App {}
