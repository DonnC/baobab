import { Injectable, NgZone, inject } from '@angular/core';
import { Observable, shareReplay } from 'rxjs';

@Injectable({ providedIn: 'root' })
export class DatetimeClock {
  private readonly zone = inject(NgZone);
  /** One shared timer, stopped when the last visible datetime unsubscribes. */
  readonly ticks = new Observable<number>(subscriber => {
    subscriber.next(Date.now());
    const timer = this.zone.runOutsideAngular(() => setInterval(() => subscriber.next(Date.now()), 1000));
    return () => clearInterval(timer);
  }).pipe(shareReplay({ bufferSize: 1, refCount: true }));
}
