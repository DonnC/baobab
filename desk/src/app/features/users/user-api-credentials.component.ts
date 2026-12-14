import { ChangeDetectionStrategy, Component, DestroyRef, effect, inject, input, output, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { ApiSecretDialogComponent } from './api-secret-dialog.component';

interface ApiCredentials { clientId: string; clientSecret: string; }
const USERS_API = '/api/users';

/** Both User views use the same permissioned API actions and one-time secret presentation. */
@Component({
  selector: 'app-user-api-credentials', imports: [ApiSecretDialogComponent], changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (canManage() && showButtons()) {
      <div class="flex flex-wrap items-center gap-4 text-sm" [title]="disabled() ? 'Save profile changes before managing API credentials.' : ''">
        <button type="button" (click)="generate()" [disabled]="busy() || disabled()" class="text-brand disabled:opacity-50">{{ enabled() ? 'Rotate API secret' : 'Generate API key' }}</button>
        @if (enabled()) { <button type="button" (click)="revoke()" [disabled]="busy() || disabled()" class="text-destructive disabled:opacity-50">Revoke API access</button> }
      </div>
    }
    @if (error()) { <p role="alert" class="mt-3 text-sm text-destructive">{{ error() }}</p> }
    @if (secret(); as value) { <app-api-secret-dialog [secret]="value" [email]="email()" (closed)="closeSecret()" /> }
  `
})
export class UserApiCredentialsComponent {
  readonly email = input.required<string>();
  readonly enabled = input(false);
  readonly canManage = input(false);
  readonly showButtons = input(true);
  readonly disabled = input(false);
  readonly changed = output<void>();
  readonly busy = signal(false);
  readonly error = signal('');
  readonly secret = signal<string | null>(null);
  private readonly http = inject(HttpClient);
  private readonly overlays = inject(OverlayManagerService);
  private readonly destroy = inject(DestroyRef);
  private pendingRefresh = false;
  constructor() { effect(() => { this.email(); this.secret.set(null); this.pendingRefresh = false; }); }
  async generate() {
    if (!this.canManage() || this.disabled() || this.busy()) return;
    const email = this.email();
    if (!await firstValueFrom(this.overlays.confirm(this.enabled() ? 'Rotate the API secret? This saves immediately and replaces the previous secret.' : 'Generate an API key and secret for this user? This saves immediately.', 'API access'))) return;
    if (this.destroy.destroyed || email !== this.email() || this.disabled() || !this.canManage()) return;
    this.busy.set(true); this.error.set('');
    try {
      const result = await firstValueFrom(this.http.post<ApiCredentials>(`${USERS_API}/${encodeURIComponent(email)}/api-credentials`, {}));
      if (!this.destroy.destroyed && email === this.email()) { this.pendingRefresh = true; this.secret.set(result.clientSecret); }
    } catch (error: unknown) { if (!this.destroy.destroyed) this.error.set(this.message(error)); }
    finally { if (!this.destroy.destroyed) this.busy.set(false); }
  }
  closeSecret() {
    this.secret.set(null);
    if (this.pendingRefresh) { this.pendingRefresh = false; this.changed.emit(); }
  }
  async revoke() {
    if (!this.canManage() || this.disabled() || this.busy()) return;
    const email = this.email();
    if (!await firstValueFrom(this.overlays.confirm('Revoke API access? This saves immediately and removes the key and secret.'))) return;
    if (this.destroy.destroyed || email !== this.email() || this.disabled() || !this.canManage()) return;
    this.busy.set(true); this.error.set('');
    try {
      await firstValueFrom(this.http.delete(`${USERS_API}/${encodeURIComponent(email)}/api-credentials`));
      if (!this.destroy.destroyed && email === this.email()) {
        this.overlays.showSuccess('API access revoked', 'The change has been saved.');
        this.changed.emit();
      }
    } catch (error: unknown) { if (!this.destroy.destroyed) this.error.set(this.message(error)); }
    finally { if (!this.destroy.destroyed) this.busy.set(false); }
  }
  private message(error: unknown) { const e = error as {error?:{message?:string}}; return e.error?.message || 'Could not update API credentials. Try again.'; }
}
