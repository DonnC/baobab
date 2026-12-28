import { ChangeDetectionStrategy, Component, inject, input, signal } from '@angular/core';
import { form, FormField, FormRoot } from '@angular/forms/signals';
import { firstValueFrom } from 'rxjs';
import { BbIcon, BbOverlay } from '@baobab/ui-angular';
import { mismatch, newPassword } from '../../core/auth/new-password';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';

/** Sets a user's password from their form: a key button that opens a small form with the new password twice. */
@Component({
  selector: 'app-user-password',
  imports: [BbIcon, FormField, FormRoot],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './user-password.component.html'
})
export class UserPasswordComponent {
  private readonly http = inject(BaobabHttpService);
  private readonly overlay = inject(BbOverlay);

  /** The user whose password is set. */
  readonly email = input.required<string>();

  protected readonly open = signal(false);
  protected readonly visible = signal(false);
  private readonly passwords = signal({ password: '', confirm: '' });
  protected readonly form = form(this.passwords, path => newPassword(path.password, path.confirm),
    { name: 'user-password', submission: { action: () => this.save() } });
  protected readonly mismatch = mismatch;

  protected toggle(): void {
    const open = !this.open();
    this.form().reset({ password: '', confirm: '' });
    this.visible.set(false);
    this.open.set(open);
  }

  private async save(): Promise<void> {
    const email = this.email();
    if (!email) return;
    try {
      await firstValueFrom(this.http.setUserPassword(email, this.passwords().password));
    } catch {
      return; // The request interceptor already said why.
    }
    this.form().reset({ password: '', confirm: '' });
    this.open.set(false);
    this.overlay.showSuccess('Password set', `${email} can sign in with the new password.`);
  }
}
