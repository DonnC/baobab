import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { SignupComponent } from './signup.component';

describe('Sign-up form', () => {
  it('waits for two equal passwords, then says why the account was refused and keeps the email', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    const fixture = TestBed.createComponent(SignupComponent);
    await fixture.whenStable();
    const page: HTMLElement = fixture.nativeElement;
    const [, email, password, confirm] = [...page.querySelectorAll('input')];
    const button = page.querySelector<HTMLButtonElement>('button[type=submit]')!;
    const type = async (field: HTMLInputElement, value: string) => {
      field.value = value;
      field.dispatchEvent(new Event('input'));
      await fixture.whenStable();
    };

    await type(email, 'ann@example.org');
    await type(password, 'one-password');
    await type(confirm, 'another');
    expect(page.textContent).toContain(`The passwords don't match.`);
    expect(button.disabled).toBe(true);

    await type(confirm, 'one-password');
    expect(page.textContent).not.toContain(`The passwords don't match.`);
    button.click();
    const request = TestBed.inject(HttpTestingController).expectOne('/api/auth/register');
    expect(request.request.body).toMatchObject({ email: 'ann@example.org', password: 'one-password' });
    request.flush({ detail: 'Sign-up is closed.' }, { status: 403, statusText: 'Forbidden' });
    await fixture.whenStable();
    expect(page.querySelector('[role=alert]')!.textContent).toBe('Sign-up is closed.');
    expect([email.value, password.value, confirm.value]).toEqual(['ann@example.org', '', '']);
  });
});
