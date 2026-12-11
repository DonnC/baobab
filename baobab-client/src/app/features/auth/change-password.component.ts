import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { BrowserAuth } from '../../core/auth/browser-auth';
import { BrandingService } from '../../core/branding/branding.service';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { DESK_ROUTE, DEV_ROUTE } from '../../utils/constants/routes.const';

/**
 * The signed-in user changes their password. After a first-time or reset password this is the only page the
 * session can open until the change is made.
 */
@Component({
  selector: 'app-change-password',
  standalone: true,
  imports: [FormsModule, IconComponent],
  templateUrl: './change-password.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ChangePasswordComponent {
  protected readonly branding = inject(BrandingService);
  protected readonly auth = inject(BrowserAuth);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  protected readonly current = signal('');
  protected readonly next = signal('');
  protected readonly confirm = signal('');
  protected readonly showPasswords = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly required = this.auth.passwordChangeRequired;
  protected readonly mismatch = computed(() => !!this.confirm() && this.next() !== this.confirm());

  protected async save(): Promise<void> {
    if (this.busy() || !this.current() || !this.next() || this.next() !== this.confirm()) return;
    this.busy.set(true); this.error.set('');
    try {
      await this.auth.changePassword(this.current(), this.next());
      await this.router.navigateByUrl(this.destination());
    } catch (error) {
      this.error.set(this.message(error));
    } finally {
      this.current.set(''); this.next.set(''); this.confirm.set('');
      this.busy.set(false);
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
    return requested?.startsWith('/desk') && !requested.startsWith('//') ? requested : `/${DESK_ROUTE}/${DEV_ROUTE}`;
  }

  private message(error: unknown): string {
    if (!(error instanceof HttpErrorResponse)) return 'The password could not be changed.';
    if (error.status === 403) return 'The current password is not correct.';
    if (error.status === 429) return 'Too many attempts. Wait before trying again.';
    if (error.status === 501) return 'Passwords are managed by your sign-in provider.';
    const message = error.error?.message;
    return error.status === 400 && typeof message === 'string' ? message : 'The password could not be changed.';
  }
}
