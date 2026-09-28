import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';

import { IconComponent } from '../../shared/ui/icon/icon.component';
import { DESK_ROUTE, DEV_ROUTE, SIGNUP_ROUTE } from '../../utils/constants/routes.const';

@Component({
  selector: 'app-login',
  standalone: true,
  imports: [FormsModule, RouterLink, IconComponent],
  templateUrl: './login.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class LoginComponent {
  protected readonly email = signal('');
  protected readonly password = signal('');
  protected readonly showPassword = signal(false);

  constructor(private readonly router: Router) {}

  protected togglePasswordVisibility(): void {
    this.showPassword.update(current => !current);
  }

  protected signIn(): void {
    void this.router.navigate(['/', DESK_ROUTE, DEV_ROUTE]);
  }

  protected updateEmail(value: string): void {
    this.email.set(value);
  }

  protected updatePassword(value: string): void {
    this.password.set(value);
  }

  protected readonly signupRoute = `/${SIGNUP_ROUTE}`;
}
