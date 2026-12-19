import { ChangeDetectionStrategy, Component, inject, input, output, signal, viewChild } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { form, FormField, FormRoot } from '@angular/forms/signals';
import { firstValueFrom } from 'rxjs';
import { BbDialog } from '@baobab/ui-angular';
import { mismatch, newPassword } from '../../core/auth/new-password';

/** An administrator sets a user's password: a first password or a reset. */
@Component({
  selector: 'app-set-password-dialog', imports: [BbDialog, FormField, FormRoot], changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formRoot]="form">
      <bb-dialog title="Set password" size="sm" (closed)="closed.emit(saved())">
        <div class="space-y-4">
          <p class="break-all text-sm text-muted-foreground">{{ email() }}</p>
          <input type="text" name="username" [value]="email()" autocomplete="username" hidden />
          <div>
            <label for="set-password-new" class="mb-1.5 block text-xs font-medium">New password</label>
            <input id="set-password-new" type="password" autocomplete="new-password"
              class="bb-input h-9 px-3 text-sm" [formField]="form.password" />
          </div>
          <div>
            <label for="set-password-confirm" class="mb-1.5 block text-xs font-medium">Confirm password</label>
            <input id="set-password-confirm" type="password" autocomplete="new-password"
              class="bb-input h-9 px-3 text-sm" [formField]="form.confirm" />
            @if (mismatch(form.confirm().errors()); as text) { <p class="mt-1 text-[11px] text-destructive">{{ text }}</p> }
          </div>
          <label class="flex items-center gap-2 text-sm">
            <input type="checkbox" [formField]="form.requireChange" />
            Ask for a new password at next sign-in
          </label>
          @for (error of form().errors(); track error) { <p role="alert" class="text-xs text-destructive">{{ error.message }}</p> }
        </div>
        <button type="button" bbDialogActions (click)="dialog().close()" class="bb-btn">Cancel</button>
        <button type="submit" bbDialogActions [disabled]="form().submitting() || form().invalid()" class="bb-btn bb-btn-primary">
          {{ form().submitting() ? 'Saving…' : 'Set password' }}
        </button>
      </bb-dialog>
    </form>`
})
export class SetPasswordDialogComponent {
  readonly email = input.required<string>();
  /** True when a password was set. */
  readonly closed = output<boolean>();
  private readonly entered = signal({ password: '', confirm: '', requireChange: true });
  protected readonly form = form(this.entered, path => newPassword(path.password, path.confirm),
    { name: 'set-password', submission: { action: () => this.save() } });
  protected readonly mismatch = mismatch;
  protected readonly saved = signal(false);
  private readonly http = inject(HttpClient);
  protected readonly dialog = viewChild.required(BbDialog);

  private async save() {
    const { password, requireChange } = this.entered();
    try {
      await firstValueFrom(this.http.put(`/api/auth/users/${encodeURIComponent(this.email())}/password`,
        { password, require_change: requireChange }));
      this.saved.set(true);
      this.dialog().close();
      return undefined;
    } catch (error) {
      const e = error as HttpErrorResponse;
      return { kind: 'server', message: e.status === 403 ? 'You may not set passwords for users.' : e.error?.detail || 'The password could not be set.' };
    } finally {
      this.entered.update(value => ({ ...value, password: '', confirm: '' }));
    }
  }
}
