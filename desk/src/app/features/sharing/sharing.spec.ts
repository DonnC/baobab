import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { RecordShareComponent } from './record-share.component';
import { SharedWithMeComponent } from './shared-with-me.component';
import { endOfDay, today } from './share-end-date';

const RECORD = '/api/shares/Task/TSK-1';
const share = (over: Record<string, unknown> = {}) => ({ id: 's1', recipientType: 'User', recipient: 'ann@example.org', access: 'Read',
  expiresAt: null, expired: false, sharedBy: 'me@example.org', reason: null, ...over });

describe('Sharing', () => {
  let http: HttpTestingController;
  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    http = TestBed.inject(HttpTestingController);
  });
  afterEach(() => http.verify());

  describe('panel', () => {
    let fixture: ComponentFixture<RecordShareComponent>;
    let page: HTMLElement;
    const settle = async (ms = 0) => { await new Promise(done => setTimeout(done, ms)); fixture.detectChanges(); };

    const open = async (shares: unknown[], canEdit = true) => {
      fixture = TestBed.createComponent(RecordShareComponent);
      page = fixture.nativeElement;
      document.body.appendChild(page);
      fixture.componentRef.setInput('documentType', 'Task');
      fixture.componentRef.setInput('name', 'TSK-1');
      fixture.componentRef.setInput('canEdit', canEdit);
      fixture.detectChanges();
      page.querySelector<HTMLButtonElement>('[data-record-share]')!.click();
      http.expectOne(RECORD).flush(shares);
      fixture.detectChanges();
    };

    it('finds a person and shares with them until the end of the chosen day', async () => {
      await open([]);
      const input = page.querySelector<HTMLInputElement>('[role=combobox]')!;
      input.value = 'ann';
      input.dispatchEvent(new Event('input'));
      await settle(250);
      http.match(request => request.url === `${RECORD}/recipients`)
        .forEach(request => request.flush([{ recipientType: 'User', id: 'u1', label: 'Ann', description: 'ann@example.org' }]));
      fixture.detectChanges();
      input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
      const date = page.querySelector<HTMLInputElement>('input[type=date]')!;
      date.value = '2099-01-31';
      date.dispatchEvent(new Event('input'));
      fixture.detectChanges();
      Array.from(page.querySelectorAll('section button')).find(button => button.textContent?.trim() === 'Share')!.dispatchEvent(new Event('click'));
      const request = http.expectOne({ method: 'POST', url: RECORD });
      expect(request.request.body).toEqual({ recipientType: 'User', recipient: 'u1', access: 'Read', expiresAt: endOfDay('2099-01-31') });
      request.flush(share());
      http.expectOne(RECORD).flush([share()]);
      await settle(250);
      expect(page.textContent).toContain('ann@example.org');
      expect(input.value).toBe('');
    });

    it('changes access without losing the end date, and stops sharing', async () => {
      await open([share({ expiresAt: '2099-01-31T21:59:59Z' })]);
      const select = page.querySelector<HTMLSelectElement>('select[aria-label="Access for ann@example.org"]')!;
      select.value = 'Edit';
      select.dispatchEvent(new Event('change'));
      const change = http.expectOne({ method: 'POST', url: RECORD });
      expect(change.request.body).toEqual(expect.objectContaining({ access: 'Edit', expiresAt: '2099-01-31T21:59:59Z' }));
      change.flush(share({ access: 'Edit' }));
      http.expectOne(RECORD).flush([share({ access: 'Edit' })]);
      fixture.detectChanges();
      page.querySelector<HTMLButtonElement>('[title="Stop sharing"]')!.click();
      http.expectOne({ method: 'DELETE', url: `${RECORD}/s1` }).flush(null);
      http.expectOne(RECORD).flush([]);
      fixture.detectChanges();
      expect(page.querySelector('ul[aria-label="Shared with"]')).toBeNull();
    });

    it('offers only viewing to someone who cannot edit, and shows ended shares as ended', async () => {
      await open([share({ expiresAt: '2020-01-01T00:00:00Z', expired: true })], false);
      expect(Array.from(page.querySelectorAll('select[aria-label=Access] option')).map(option => option.textContent)).toEqual(['Can view']);
      expect(page.textContent).toContain('Ended');
      expect(page.textContent).toContain('No access');
    });

    afterEach(() => { page.remove(); fixture.destroy(); });
  });

  it('lists what others shared, opening the record', () => {
    const fixture = TestBed.createComponent(SharedWithMeComponent);
    http.expectOne(request => request.url === '/api/shares').flush([{ documentType: 'Task', documentLabel: 'Task', name: 'TSK-1', title: 'Fix the gate',
        access: 'Edit', expiresAt: null, sharedBy: 'ann@example.org', sharedAt: '2026-12-01T08:00:00Z' }]);
    fixture.detectChanges();
    const link = fixture.nativeElement.querySelector('a');
    expect(link.getAttribute('href')).toBe('/desk/app/Task/TSK-1');
    expect(link.textContent).toContain('Fix the gate');
    expect(fixture.nativeElement.textContent).not.toContain('Show more');
  });

  it('ends a share with the local day', () => {
    expect(endOfDay('')).toBeNull();
    expect(new Date(endOfDay('2099-01-31')!).getDate()).toBe(31);
    expect(today(new Date(2026, 0, 5))).toBe('2026-01-05');
  });
});
