import { TestBed } from '@angular/core/testing';
import { Clipboard } from '@angular/cdk/clipboard';
import { ApiSecretDialogComponent } from './api-secret-dialog.component';

describe('API secret dialog', () => {
  it('opens a secret-only modal, copies the secret and closes on Done', async () => {
    const write = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue();
    const copy = vi.fn().mockName('copy').mockReturnValue(true);
    TestBed.configureTestingModule({ imports: [ApiSecretDialogComponent], providers: [{ provide: Clipboard, useValue: { copy } }] });
    const fixture = TestBed.createComponent(ApiSecretDialogComponent);
    fixture.componentRef.setInput('secret', 'test-secret');
    fixture.componentRef.setInput('email', 'user@example.org');
    fixture.detectChanges();
    await fixture.whenStable();
    const dialog: HTMLDialogElement = fixture.nativeElement.querySelector('dialog');
    expect(dialog.open).toBe(true);
    expect(fixture.nativeElement.textContent).not.toContain('Client ID');
    expect(fixture.nativeElement.querySelectorAll('button[title^="Copy"]').length).toBe(1);
    fixture.nativeElement.querySelector('[aria-label="Copy API secret"]').click();
    await fixture.whenStable();
    expect(write).toHaveBeenCalledWith('test-secret');
    expect(copy).not.toHaveBeenCalled();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Copied to clipboard.');
    fixture.nativeElement.querySelector('dialog').close();
    expect(dialog.open).toBe(false);
    fixture.destroy();
  });
  it('keeps the one-time values available when clipboard copying fails', async () => {
    vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(new Error('Clipboard blocked'));
    TestBed.configureTestingModule({ imports: [ApiSecretDialogComponent], providers: [{ provide: Clipboard, useValue: { copy: () => false } }] });
    const fixture = TestBed.createComponent(ApiSecretDialogComponent);
    fixture.componentRef.setInput('secret', 'test-secret');
    fixture.detectChanges();
    await fixture.whenStable();
    await fixture.componentInstance.copy();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Select the value and copy it manually.');
    expect(fixture.nativeElement.textContent).toContain('test-secret');
    fixture.destroy();
  });
});
