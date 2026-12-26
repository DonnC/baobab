import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { form, FormField, FormRoot, required } from '@angular/forms/signals';
import { firstValueFrom } from 'rxjs';
import { BrandingService } from '../../core/branding/branding.service';
import { mismatch, newPassword } from '../../core/auth/new-password';
import { RequestContextService } from '../../core/auth/request-context.service';
import { LOGIN_ROUTE } from '../../utils/constants/routes.const';

/**
 * A forgotten password, in two steps on one page: without a token it asks for the email and sends a link; the link
 * opens it again with a token, to choose the new password. Works for accounts with a Baobab password; a directory
 * account's password is changed in the directory.
 */
@Component({
  selector: 'app-reset-password',
  standalone: true,
  imports: [FormField, FormRoot, RouterLink],
  templateUrl: './reset-password.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ResetPasswordComponent {
  protected readonly branding = inject(BrandingService);
  private readonly http = inject(HttpClient);
  private readonly context = inject(RequestContextService);
  private readonly query = inject(ActivatedRoute).snapshot.queryParamMap;
  protected readonly token = this.query.get('token') ?? '';
  private readonly workspace = this.query.get('workspace') || this.context.tenantId();
  protected readonly loginRoute = `/${LOGIN_ROUTE}`;
  protected readonly mismatch = mismatch;
  protected readonly done = signal(false);

  private readonly ask = signal({ email: '' });
  protected readonly askForm = form(this.ask, path => required(path.email),
    { name: 'forgot', submission: { action: () => this.sendLink() } });

  private readonly choice = signal({ password: '', confirm: '' });
  protected readonly chooseForm = form(this.choice, path => newPassword(path.password, path.confirm),
    { name: 'reset', submission: { action: () => this.setPassword() } });

  private headers() {
    return { headers: new HttpHeaders({ 'X-Baobab-Tenant': this.workspace }) };
  }

  private async sendLink() {
    try {
      await firstValueFrom(this.http.post('/api/auth/password/forgot', { email: this.ask().email.trim() }, this.headers()));
      this.done.set(true);
      return undefined;
    } catch (error: unknown) {
      const status = (error as { status?: number }).status;
      return { kind: 'server', message: status === 429 ? 'Too many requests. Try again later.' : 'Could not send the link. Try again later.' };
    }
  }

  private async setPassword() {
    try {
      await firstValueFrom(this.http.post('/api/auth/password/reset', { token: this.token, password: this.choice().password }, this.headers()));
      this.done.set(true);
      return undefined;
    } catch (error: unknown) {
      const e = error as { error?: { detail?: string } };
      return { kind: 'server', message: e.error?.detail || 'Could not change the password. Ask for a new link.' };
    } finally {
      this.choice.set({ password: '', confirm: '' });
    }
  }
}
