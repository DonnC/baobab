import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { form, FormField, FormRoot, maxLength, required } from '@angular/forms/signals';
import { ActivatedRoute, Router } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { BbIcon } from '@baobab/ui-angular';
import { BrowserAuth } from '../../core/auth/browser-auth';
import { mismatch, newPassword } from '../../core/auth/new-password';
import { BrandingService } from '../../core/branding/branding.service';
import { DESK_ROUTE, DEV_ROUTE } from '../../utils/constants/routes.const';

/**
 * The signed-in user changes their password. After a first-time or reset password this is the only page the
 * session can open until the change is made.
 */
@Component({
  selector: 'app-change-password',
  standalone: true,
  imports: [FormField, FormRoot, BbIcon],
  templateUrl: './change-password.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ChangePasswordComponent {
  protected readonly branding = inject(BrandingService);
  protected readonly auth = inject(BrowserAuth);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly passwords = signal({ current: '', next: '', confirm: '' });
  protected readonly form = form(this.passwords, path => {
    required(path.current);
    maxLength(path.current, 1024);
    newPassword(path.next, path.confirm);
  }, { name: 'change-password', submission: { action: () => this.save() } });
  protected readonly mismatch = mismatch;
  protected readonly showPasswords = signal(false);
  protected readonly required = this.auth.passwordChangeRequired;

  private async save() {
    const { current, next } = this.passwords();
    try {
      await this.auth.changePassword(current, next);
      await this.router.navigateByUrl(this.destination());
      return undefined;
    } catch (error) {
      return { kind: 'server', message: this.message(error) };
    } finally {
      this.passwords.set({ current: '', next: '', confirm: '' });
    }
  }

  protected async back(): Promise<void> {
    await this.router.navigateByUrl(this.destination());
  }

  protected async signOut(): Promise<void> {
    await this.auth.logout();
  }

  private destination(): string {
    const requested = this.route.snapshot.queryParamMap.get('returnUrl');
    return requested?.startsWith('/') && !requested.startsWith('//') && !requested.startsWith('/\\') && !requested.startsWith('/login')
      ? requested : `/${DESK_ROUTE}/${DEV_ROUTE}`;
  }

  private message(error: unknown): string {
    if (!(error instanceof HttpErrorResponse)) return 'The password could not be changed.';
    if (error.status === 403) return 'The current password is not correct.';
    if (error.status === 429) return 'Too many attempts. Wait before trying again.';
    if (error.status === 501) return 'Passwords are managed by your sign-in provider.';
    const message = error.error?.detail;
    return error.status === 400 && typeof message === 'string' ? message : 'The password could not be changed.';
  }
}
