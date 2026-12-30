import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { form, FormField, FormRoot, maxLength, required } from '@angular/forms/signals';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { BbIcon } from '@baobab/ui-angular';
import { BrowserAuth } from '../../core/auth/browser-auth';
import { BrandingService } from '../../core/branding/branding.service';
import { CONFIRMED_FLAG, safeBack } from '../../core/auth/identity-confirmation';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';

/**
 * Confirming who you are before a sensitive change. Reached by a full page load and running no form scripts, so
 * nothing on the page that sent the person here can read what they type. It refuses to work inside a frame or in a
 * window another page opened.
 */
@Component({
  selector: 'app-confirm-identity',
  standalone: true,
  imports: [FormField, FormRoot, BbIcon],
  templateUrl: './confirm-identity.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ConfirmIdentityComponent {
  protected readonly branding = inject(BrandingService);
  protected readonly auth = inject(BrowserAuth);
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly value = signal({ password: '' });
  protected readonly form = form(this.value, path => {
    required(path.password);
    maxLength(path.password, 1024);
  }, { name: 'confirm-identity', submission: { action: () => this.confirm() } });
  protected readonly showPassword = signal(false);
  /** Inside a frame, or opened by another page's script: that page could reach this one, so it is not used. */
  protected readonly unsafe = window.top !== window.self || !!window.opener;

  private async confirm() {
    try {
      await firstValueFrom(this.http.post('/api/auth/confirm', { password: this.value().password }, { context: silentHttpContext() }));
      sessionStorage.setItem(CONFIRMED_FLAG, '1');
      location.assign(this.back());
      return undefined;
    } catch (error) {
      return { kind: 'server', message: this.message(error) };
    } finally {
      this.value.set({ password: '' });
    }
  }

  protected cancel(): void {
    location.assign(this.back());
  }

  private back(): string {
    return safeBack(this.route.snapshot.queryParamMap.get('back'), new URL('desk', document.baseURI).pathname);
  }

  private message(error: unknown): string {
    if (!(error instanceof HttpErrorResponse)) return 'It could not be confirmed. Try again.';
    if (error.status === 429) return 'Too many attempts. Wait a few minutes and try again.';
    if (error.status === 401) return 'You are signed out. Sign in again.';
    return 'That password is not right.';
  }
}
