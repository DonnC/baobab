import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { BrandingService } from '../../core/branding/branding.service';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { BrowserAuth } from '../../core/auth/browser-auth';
import { RequestContextService } from '../../core/auth/request-context.service';

import { IconComponent } from '../../shared/ui/icon/icon.component';
import { DESK_ROUTE, DEV_ROUTE, SIGNUP_ROUTE } from '../../utils/constants/routes.const';

@Component({
  selector: 'app-login',
  standalone: true,
  imports: [FormsModule, IconComponent],
  templateUrl: './login.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class LoginComponent {
  protected readonly email = signal('');
  protected readonly password = signal('');
  protected readonly showPassword = signal(false);
  protected readonly branding = inject(BrandingService);
  private readonly auth = inject(BrowserAuth);
  private readonly route = inject(ActivatedRoute);
  protected readonly tenant = signal(inject(RequestContextService).tenantId());
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  constructor(private readonly router: Router) {}

  protected togglePasswordVisibility(): void {
    this.showPassword.update(current => !current);
  }

  protected async signIn(): Promise<void> {
    if (this.busy() || !this.email().trim() || !this.password() || !this.tenant().trim()) return;
    this.busy.set(true); this.error.set('');
    try {
      await this.auth.login(this.email().trim(), this.password(), this.tenant().trim());
      const requested = this.route.snapshot.queryParamMap.get('returnUrl');
      const destination = requested?.startsWith('/desk') && !requested.startsWith('//') ? requested : `/${DESK_ROUTE}/${DEV_ROUTE}`;
      if (this.auth.passwordChangeRequired()) {
        await this.router.navigate(['/change-password'], { queryParams: { returnUrl: destination } });
        return;
      }
      await this.router.navigateByUrl(destination);
    } catch (error) {
      const status = error instanceof HttpErrorResponse ? error.status : 0;
      this.error.set(status === 401 ? 'The credentials or workspace are not valid.' : status === 429
        ? 'Too many sign-in attempts. Wait before trying again.' : 'Sign-in is unavailable. Check your connection or authentication setup.');
    } finally { this.password.set(''); this.busy.set(false); }
  }

  protected updateEmail(value: string): void {
    this.email.set(value);
  }

  protected updatePassword(value: string): void {
    this.password.set(value);
  }

  protected readonly signupRoute = `/${SIGNUP_ROUTE}`;
}
