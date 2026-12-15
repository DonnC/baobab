import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';

import { EmptyStateComponent } from '../../shared/ui/empty-state/empty-state.component';
import { loadFailure } from './load-failure';

describe('A failed load', () => {
  it('offers another try only when it may help', () => {
    for (const status of [0, 500, 503]) expect(loadFailure(new HttpErrorResponse({ status })).retry).withContext(`${status}`).toBeTrue();
    for (const status of [403, 404]) expect(loadFailure(new HttpErrorResponse({ status })).retry).withContext(`${status}`).toBeFalse();
    expect(loadFailure(new TypeError('x')).retry).toBeTrue();
  });

  it('shows a button only when there is something to do', () => {
    const fixture = TestBed.createComponent(EmptyStateComponent);
    fixture.componentRef.setInput('title', 'This record can\'t be opened');
    fixture.componentRef.setInput('message', 'Something went wrong.');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('button')).toBeNull();

    let retries = 0;
    fixture.componentInstance.acted.subscribe(() => retries++);
    fixture.componentRef.setInput('action', 'Retry');
    fixture.detectChanges();
    fixture.nativeElement.querySelector('button').click();
    expect(retries).toBe(1);
  });
});
