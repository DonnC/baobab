import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, input, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ConnectedPosition, Overlay, OverlayModule } from '@angular/cdk/overlay';
import { DatetimeClock } from './datetime-clock.service';
import { datetimeDisplay } from '../../../utils/helpers/datetime-display.helper';

let nextTooltipId = 0;

@Component({
  selector: 'app-datetime',
  imports: [OverlayModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: ':host { display: inline; } time { cursor: help; border-radius: 2px; } time:focus-visible { outline: 2px solid currentColor; outline-offset: 2px; }',
  template: `
    @if (display(); as date) {
      @if (date.iso) {
        <time cdkOverlayOrigin #origin="cdkOverlayOrigin" [attr.datetime]="date.iso" tabindex="0"
          [attr.aria-label]="date.label + ': ' + date.full" [attr.aria-describedby]="open() ? tooltipId : null"
          (mouseenter)="show()" (mouseleave)="scheduleHide()" (focus)="show()" (blur)="scheduleHide()"
          (click)="show()" (keydown.escape)="hide()">{{ date.label }}</time>
        <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="origin" [cdkConnectedOverlayOpen]="open()"
          [cdkConnectedOverlayPositions]="positions" [cdkConnectedOverlayViewportMargin]="8" [cdkConnectedOverlayPush]="true"
          [cdkConnectedOverlayScrollStrategy]="scrollStrategy" (overlayOutsideClick)="hide()"
          (overlayKeydown)="$event.key === 'Escape' && hide()" (detach)="hide()">
          <div role="tooltip" [id]="tooltipId" (mouseenter)="show()" (mouseleave)="scheduleHide()"
            class="max-w-[calc(100vw-16px)] rounded-md border border-border bg-card px-3 py-2 text-xs text-foreground shadow-lg">
            {{ date.full }}
          </div>
        </ng-template>
      } @else {
        <span>{{ date.label }}</span>
      }
    }
  `
})
export class Datetime {
  readonly value = input<unknown>(null);
  private readonly now = toSignal(inject(DatetimeClock).ticks, { initialValue: Date.now() });
  protected readonly display = computed(() => datetimeDisplay(this.value(), this.now()));
  protected readonly open = signal(false);
  protected readonly tooltipId = `baobab-datetime-${++nextTooltipId}`;
  protected readonly scrollStrategy = inject(Overlay).scrollStrategies.reposition();
  protected readonly positions: ConnectedPosition[] = [
    { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 6 },
    { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom', offsetY: -6 },
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 6 }
  ];
  private hideTimer?: ReturnType<typeof setTimeout>;

  constructor() {
    inject(DestroyRef).onDestroy(() => clearTimeout(this.hideTimer));
  }
  protected show(): void { clearTimeout(this.hideTimer); this.open.set(true); }
  protected hide(): void { clearTimeout(this.hideTimer); this.open.set(false); }
  protected scheduleHide(): void {
    clearTimeout(this.hideTimer);
    this.hideTimer = setTimeout(() => this.open.set(false), 150);
  }
}
