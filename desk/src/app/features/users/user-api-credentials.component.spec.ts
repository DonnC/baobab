import { TestBed } from '@angular/core/testing';
import { fakeTime } from '../../../testing/time';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { of } from 'rxjs';
import { UserApiCredentialsComponent } from './user-api-credentials.component';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';

describe('Shared User API credentials controls', () => {
  function setup() {
    TestBed.configureTestingModule({ imports: [UserApiCredentialsComponent], providers: [provideHttpClient(), provideHttpClientTesting()] });
    const fixture = TestBed.createComponent(UserApiCredentialsComponent);
    fixture.componentRef.setInput('email', 'alice@example.org');
    fixture.componentRef.setInput('canManage', true);
    fixture.detectChanges();
    vi.spyOn(TestBed.inject(OverlayManagerService), 'confirm').mockReturnValue(of(true));
    return { fixture, http: TestBed.inject(HttpTestingController) };
  }
  it('retains the one-time secret until dismissal before refreshing the parent form', fakeTime(async (tick) => {
    const { fixture, http } = setup();
    const changed = vi.fn().mockName('changed');
    fixture.componentInstance.changed.subscribe(changed);
    void fixture.componentInstance.generate();
    await tick();
    http.expectOne('/api/users/alice%40example.org/api-credentials').flush({ clientId: 'bbk_test', clientSecret: 'bbs_test' });
    await tick();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('dialog')).toBeTruthy();
    expect(fixture.nativeElement.textContent).toContain('bbs_test');
    expect(fixture.nativeElement.textContent).not.toContain('bbk_test');
    expect(changed).not.toHaveBeenCalled();
    fixture.componentInstance.closeSecret();
    expect(changed).toHaveBeenCalledTimes(1);
    expect(fixture.componentInstance.secret()).toBeNull();
    http.verify();
    fixture.destroy();
  }));
  it('discards a secret when the viewed user changed while generation was pending', fakeTime(async (tick) => {
    const { fixture, http } = setup();
    void fixture.componentInstance.generate();
    await tick();
    const request = http.expectOne('/api/users/alice%40example.org/api-credentials');
    fixture.componentRef.setInput('email', 'bob@example.org');
    fixture.detectChanges();
    request.flush({ clientId: 'bbk_test', clientSecret: 'bbs_test' });
    await tick();
    fixture.detectChanges();
    expect(fixture.componentInstance.secret()).toBeNull();
    expect(fixture.nativeElement.querySelector('dialog')).toBeNull();
    http.verify();
    fixture.destroy();
  }));
  it('requires a clean saved form before generating credentials', fakeTime(async (tick) => {
    const { fixture, http } = setup();
    fixture.componentRef.setInput('disabled', true);
    fixture.detectChanges();
    void fixture.componentInstance.generate();
    await tick();
    expect(fixture.nativeElement.querySelector('button').disabled).toBe(true);
    http.verify();
    fixture.destroy();
  }));
  it('makes revocation an explicit immediate command and acknowledges the saved result', fakeTime(async (tick) => {
    const { fixture, http } = setup();
    fixture.componentRef.setInput('enabled', true);
    fixture.detectChanges();
    const overlay = TestBed.inject(OverlayManagerService);
    const success = vi.spyOn(overlay, 'showSuccess').mockReturnValue(undefined);
    const changed = vi.fn().mockName('changed');
    fixture.componentInstance.changed.subscribe(changed);
    void fixture.componentInstance.revoke();
    await tick();
    expect(overlay.confirm).toHaveBeenCalledWith(expect.stringMatching('saves immediately'));
    http.expectOne({ method: 'DELETE', url: '/api/users/alice%40example.org/api-credentials' }).flush(null);
    await tick();
    expect(success).toHaveBeenCalledWith('API access revoked', 'The change has been saved.');
    expect(changed).toHaveBeenCalledTimes(1);
    http.verify();
    fixture.destroy();
  }));

});
