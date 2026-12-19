import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { BbDialog } from './dialog.js';

@Component({
  imports: [BbDialog],
  template: `@if (open()) {<bb-dialog title="New task" (closed)="open.set(false)"><p>Body</p><button bbDialogActions>Save</button></bb-dialog>}`
})
class Host {
  readonly open = signal(true);
}

describe('Dialog', () => {
  it('opens as a modal named by its title, puts actions in the footer and tells its owner when closed', async () => {
    const fixture = TestBed.createComponent(Host);
    document.body.append(fixture.nativeElement);
    await fixture.whenStable();
    const dialog: HTMLDialogElement = fixture.nativeElement.querySelector('dialog');
    expect(dialog.open).toBe(true);
    expect(document.getElementById(dialog.getAttribute('aria-labelledby')!)!.textContent).toBe('New task');
    expect(dialog.querySelector('footer')!.textContent).toBe('Save');

    dialog.querySelector<HTMLButtonElement>('[aria-label=Close]')!.click();
    await vi.waitFor(() => expect(fixture.componentInstance.open()).toBe(false));
  });
});
