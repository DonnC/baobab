import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';

import { IconComponent } from '../../shared/ui/icon/icon.component';
import { DESK_ROUTE, DEV_ROUTE, LOGIN_ROUTE } from '../../utils/constants/routes.const';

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
  protected readonly showPassword = signal(false);

  constructor(private readonly router: Router) {}

  protected togglePasswordVisibility(): void {
    this.showPassword.update(current => !current);
  }

  protected createAccount(): void {
    void this.router.navigate(['/', DESK_ROUTE, DEV_ROUTE]);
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
