import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { BrandingService } from '../../core/branding/branding.service';
import { form, FormField, FormRoot, maxLength, required } from '@angular/forms/signals';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { BbIcon } from '@baobab/ui-angular';
import { BrowserAuth } from '../../core/auth/browser-auth';
import { RequestContextService } from '../../core/auth/request-context.service';

import { DESK_ROUTE, DEV_ROUTE, RESET_PASSWORD_ROUTE, SIGNUP_ROUTE } from '../../utils/constants/routes.const';

@Component({
  selector: 'app-login',
  standalone: true,
  imports: [FormField, FormRoot, BbIcon, RouterLink],
  templateUrl: './login.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class LoginComponent {
  protected readonly showPassword = signal(false);
  protected readonly branding = inject(BrandingService);
  private readonly auth = inject(BrowserAuth);
  private readonly route = inject(ActivatedRoute);
  private readonly credentials = signal({ tenant: inject(RequestContextService).tenantId(), email: '', password: '' });
  protected readonly form = form(this.credentials, path => {
    required(path.tenant);
    maxLength(path.tenant, 100);
    required(path.email);
    maxLength(path.email, 254);
    required(path.password);
    maxLength(path.password, 1024);
  }, { name: 'login', submission: { action: () => this.signIn() } });

  constructor(private readonly router: Router) {}

  protected togglePasswordVisibility(): void {
    this.showPassword.update(current => !current);
  }

  private async signIn() {
    const { tenant, email, password } = this.credentials();
    try {
      await this.auth.login(email.trim(), password, tenant.trim());
    } catch (error) {
      this.form.password().value.set('');
      const status = error instanceof HttpErrorResponse ? error.status : 0;
      return { kind: 'server', message: status === 401 ? 'The credentials or workspace are not valid.' : status === 429
        ? 'Too many sign-in attempts. Wait before trying again.' : 'Sign-in is unavailable. Check your connection or authentication setup.' };
    }
    try {
      const requested = this.route.snapshot.queryParamMap.get('returnUrl');
      // Any address on this site, such as a web page outside Desk; never another site.
      const destination = requested?.startsWith('/') && !requested.startsWith('//') && !requested.startsWith('/\\') && !requested.startsWith('/login')
        ? requested : `/${DESK_ROUTE}/${DEV_ROUTE}`;
      if (this.auth.passwordChangeRequired()) {
        await this.router.navigate(['/change-password'], { queryParams: { returnUrl: destination } });
        return undefined;
      }
      await this.router.navigateByUrl(destination);
      return undefined;
    } catch {
      // Signed in, but this page is older than Desk (Desk was updated or restarted): load Desk afresh.
      window.location.assign(new URL(`${DESK_ROUTE}/${DEV_ROUTE}`, document.baseURI).href);
      return undefined;
    } finally { this.form.password().value.set(''); }
  }

  protected readonly signupRoute = `/${SIGNUP_ROUTE}`;
  protected readonly resetRoute = `/${RESET_PASSWORD_ROUTE}`;
}
