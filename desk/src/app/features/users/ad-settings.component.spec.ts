import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { AdSettingsComponent } from './ad-settings.component';

describe('Directory settings form', () => {
  it('locks what the deployment sets, and can save again after a failure', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    const fixture = TestBed.createComponent(AdSettingsComponent);
    const http = TestBed.inject(HttpTestingController);
    const address = '/api/authentication/ad-settings';
    http.expectOne(address).flush({ enabled: 'true', url: 'ldaps://a.example.org', base: 'DC=example', 'domain-scope': false, overriddenFields: ['url'] });
    await fixture.whenStable();
    const page: HTMLElement = fixture.nativeElement;
    const [enabled, url, base] = [...page.querySelectorAll('input')];
    expect([enabled.checked, url.readOnly, base.readOnly]).toEqual([true, true, false]);

    base.value = 'DC=other';
    base.dispatchEvent(new Event('input'));
    const save = async () => {
      page.querySelector('form')!.dispatchEvent(new Event('submit', { cancelable: true }));
      return http.expectOne({ method: 'PUT', url: address });
    };
    (await save()).flush({}, { status: 400, statusText: 'Bad Request' });
    await fixture.whenStable();
    expect(page.querySelector('[role=alert]')!.textContent).toContain('Could not save');
    expect(base.value).toBe('DC=other');

    const again = await save();
    expect(again.request.body).toMatchObject({ enabled: 'true', url: 'ldaps://a.example.org', base: 'DC=other', 'domain-scope': 'false', 'bind-password': '' });
    again.flush({ ...again.request.body, restartRequired: true });
    await fixture.whenStable();
    expect(page.querySelector('[role=status]')!.textContent).toContain('Settings saved');
  });
});
