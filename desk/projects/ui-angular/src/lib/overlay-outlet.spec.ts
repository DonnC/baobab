import { TestBed } from '@angular/core/testing';

import { BbOverlay } from './overlay.js';
import { BbOverlayOutlet } from './overlay-outlet.js';

describe('Confirmation', () => {
  it.each([['confirm', true], ['', false]])('closing with "%s" answers %s', async (value, expected) => {
    const fixture = TestBed.createComponent(BbOverlayOutlet);
    document.body.append(fixture.nativeElement);
    const answer = vi.fn();
    TestBed.inject(BbOverlay).confirm('Delete it?').subscribe(answer);
    await fixture.whenStable();
    const dialog: HTMLDialogElement = fixture.nativeElement.querySelector('dialog');
    expect(dialog.open).toBe(true);

    dialog.close(value);
    await vi.waitFor(() => expect(answer).toHaveBeenCalledExactlyOnceWith(expected));
    await fixture.whenStable();
    expect(fixture.nativeElement.querySelector('dialog')).toBeNull();
  });
});
