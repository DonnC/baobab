import { Injectable } from '@angular/core';
import { Subject } from 'rxjs';

/** A form script's `frm.print()` opens the record's Print dialog, with its layouts and PDF, instead of printing the page. */
@Injectable({ providedIn: 'root' })
export class PrintRequestsService {
  private readonly requests = new Subject<void>();
  readonly requested$ = this.requests.asObservable();

  request(): void {
    this.requests.next();
  }
}
