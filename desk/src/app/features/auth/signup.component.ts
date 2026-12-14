import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { BrandingService } from '../../core/branding/branding.service';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';

import { HttpClient, HttpHeaders } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { RequestContextService } from '../../core/auth/request-context.service';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { LOGIN_ROUTE } from '../../utils/constants/routes.const';

@Component({
  selector: 'app-signup',
  standalone: true,
  imports: [FormsModule, RouterLink, IconComponent],
  templateUrl: './signup.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class SignupComponent {
  protected readonly fullName = signal('');
  protected readonly email = signal('');
  protected readonly password = signal('');
  protected readonly confirmPassword = signal('');
  protected readonly showPassword = signal(false);

  protected readonly branding = inject(BrandingService);
  private readonly http = inject(HttpClient);
  private readonly context = inject(RequestContextService);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly created = signal(false);
  constructor(private readonly router: Router) {}

  protected togglePasswordVisibility(): void {
    this.showPassword.update(current => !current);
  }

  protected async createAccount(): Promise<void> {
    if (this.busy() || !this.email().trim() || !this.password()) return;
    if (this.password() !== this.confirmPassword()) { this.error.set('Passwords do not match.'); return; }
    this.busy.set(true); this.error.set('');
    try {
      const tenant = this.context.tenantId();
      await firstValueFrom(this.http.post('/api/auth/register', {tenantId: tenant, email: this.email().trim(),
        password: this.password(), firstName: this.fullName().trim()}, {headers: new HttpHeaders({'X-Baobab-Tenant':tenant})}));
      this.created.set(true);
    } catch (error: unknown) { const e = error as {error?: {message?: string}}; this.error.set(e.error?.message || 'Could not create the account. Contact your workspace administrator.'); }
    finally { this.password.set(''); this.confirmPassword.set(''); this.busy.set(false); }
  }

  protected updateFullName(value: string): void {
    this.fullName.set(value);
  }

  protected updateEmail(value: string): void {
    this.email.set(value);
  }

  protected updatePassword(value: string): void {
    this.password.set(value);
  }

  protected readonly loginRoute = `/${LOGIN_ROUTE}`;
}
