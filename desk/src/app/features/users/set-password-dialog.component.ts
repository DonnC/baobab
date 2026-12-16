import { afterNextRender, ChangeDetectionStrategy, Component, computed, ElementRef, inject, input, output, signal, viewChild } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { IconComponent } from '../../shared/ui/icon/icon.component';

/** An administrator sets a user's password: a first password or a reset. */
@Component({
  selector: 'app-set-password-dialog', imports: [IconComponent, FormsModule], changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dialog #dialog aria-labelledby="set-password-title" (close)="closed.emit(saved())"
      class="fixed inset-0 m-auto w-[calc(100%_-_2rem)] max-w-md rounded-xl border border-border bg-card p-0 text-foreground shadow-xl backdrop:bg-slate-950/40">
      <form (ngSubmit)="save()" #passwordForm="ngForm">
        <header class="flex items-center justify-between gap-4 border-b border-border px-6 py-4">
          <h2 id="set-password-title" class="text-lg font-semibold">Set password</h2>
          <button type="button" aria-label="Close" (click)="dismiss()" class="rounded-md p-2 hover:bg-accent"><app-icon name="x" [size]="16" /></button>
        </header>
        <div class="space-y-4 p-6">
          <p class="break-all text-sm text-muted-foreground">{{ email() }}</p>
          <input type="text" name="username" [value]="email()" autocomplete="username" hidden />
          <div>
            <label for="set-password-new" class="mb-1.5 block text-xs font-medium">New password</label>
            <input id="set-password-new" name="password" type="password" required maxlength="72" autocomplete="new-password"
              class="ui-input h-9 px-3 text-sm" [ngModel]="password()" (ngModelChange)="password.set($event)" />
          </div>
          <div>
            <label for="set-password-confirm" class="mb-1.5 block text-xs font-medium">Confirm password</label>
            <input id="set-password-confirm" name="confirm" type="password" required maxlength="72" autocomplete="new-password"
              class="ui-input h-9 px-3 text-sm" [ngModel]="confirm()" (ngModelChange)="confirm.set($event)" />
            @if (mismatch()) { <p class="mt-1 text-[11px] text-destructive">The passwords don't match.</p> }
          </div>
          <label class="flex items-center gap-2 text-sm">
            <input type="checkbox" name="requireChange" [ngModel]="requireChange()" (ngModelChange)="requireChange.set($event)" />
            Ask for a new password at next sign-in
          </label>
          @if (error()) { <p role="alert" class="text-xs text-destructive">{{ error() }}</p> }
        </div>
        <footer class="flex justify-end gap-2 border-t border-border px-6 py-4">
          <button type="button" (click)="dismiss()" class="rounded-lg border border-border px-4 py-2 text-sm">Cancel</button>
          <button type="submit" [disabled]="busy() || passwordForm.invalid || mismatch()" class="rounded-lg bg-brand px-4 py-2 text-sm font-medium text-white disabled:opacity-50">
            {{ busy() ? 'Saving…' : 'Set password' }}
          </button>
        </footer>
      </form>
    </dialog>`
})
export class SetPasswordDialogComponent {
  readonly email = input.required<string>();
  /** True when a password was set. */
  readonly closed = output<boolean>();
  protected readonly password = signal('');
  protected readonly confirm = signal('');
  protected readonly requireChange = signal(true);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly saved = signal(false);
  protected readonly mismatch = computed(() => !!this.confirm() && this.password() !== this.confirm());
  private readonly http = inject(HttpClient);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');
  constructor() { afterNextRender(() => this.dialog().nativeElement.showModal()); }

  dismiss() { this.dialog().nativeElement.close(); }

  async save() {
    if (this.busy() || !this.password() || this.mismatch()) return;
    this.busy.set(true); this.error.set('');
    try {
      await firstValueFrom(this.http.put(`/api/auth/users/${encodeURIComponent(this.email())}/password`,
        { password: this.password(), require_change: this.requireChange() }));
      this.saved.set(true);
      this.dismiss();
    } catch (error) {
      const e = error as HttpErrorResponse;
      this.error.set(e.status === 403 ? 'You may not set passwords for users.' : e.error?.detail || 'The password could not be set.');
    } finally {
      this.password.set(''); this.confirm.set('');
      this.busy.set(false);
    }
  }
}
