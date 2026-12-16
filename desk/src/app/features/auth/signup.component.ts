import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { BrandingService } from '../../core/branding/branding.service';
import { form, FormField, FormRoot, required } from '@angular/forms/signals';
import { Router, RouterLink } from '@angular/router';

import { HttpClient, HttpHeaders } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { mismatch, newPassword } from '../../core/auth/new-password';
import { RequestContextService } from '../../core/auth/request-context.service';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { LOGIN_ROUTE } from '../../utils/constants/routes.const';

@Component({
  selector: 'app-signup',
  standalone: true,
  imports: [FormField, FormRoot, RouterLink, IconComponent],
  templateUrl: './signup.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class SignupComponent {
  private readonly account = signal({ fullName: '', email: '', password: '', confirm: '' });
  protected readonly form = form(this.account, path => {
    required(path.email);
    newPassword(path.password, path.confirm);
  }, { name: 'signup', submission: { action: () => this.createAccount() } });
  protected readonly mismatch = mismatch;
  protected readonly showPassword = signal(false);

  protected readonly branding = inject(BrandingService);
  private readonly http = inject(HttpClient);
  private readonly context = inject(RequestContextService);
  protected readonly created = signal(false);
  constructor(private readonly router: Router) {}

  protected togglePasswordVisibility(): void {
    this.showPassword.update(current => !current);
  }

  private async createAccount() {
    const { fullName, email, password } = this.account();
    try {
      const tenant = this.context.tenantId();
      await firstValueFrom(this.http.post('/api/auth/register', {tenantId: tenant, email: email.trim(),
        password, firstName: fullName.trim()}, {headers: new HttpHeaders({'X-Baobab-Tenant':tenant})}));
      this.created.set(true);
      return undefined;
    } catch (error: unknown) { const e = error as {error?: {detail?: string}}; return { kind: 'server', message: e.error?.detail || 'Could not create the account. Contact your workspace administrator.' }; }
    finally { this.account.update(value => ({ ...value, password: '', confirm: '' })); }
  }

  protected readonly loginRoute = `/${LOGIN_ROUTE}`;
}
