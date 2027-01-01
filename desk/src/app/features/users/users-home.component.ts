import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { RouterLink } from '@angular/router';
import { BbIcon } from '@baobab/ui-angular';
import { firstValueFrom } from 'rxjs';

import { AppHomeComponent } from '../module-home/app-home.component';
import { DESK_ROUTE } from '../../utils/constants/routes.const';

interface Provider { canManageAuthentication?: boolean; authenticationSettingsOff?: boolean }

/** Access › Users: a home like an app's for people, roles, permissions, connected apps and sign-in settings. */
@Component({
  selector: 'app-users-home',
  imports: [AppHomeComponent, BbIcon, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
<section class="flex-1 overflow-y-auto">
  <div class="mx-auto max-w-5xl px-4 py-6 sm:px-8 sm:py-8">
    <div class="mb-6 flex flex-wrap items-center justify-between gap-x-4 gap-y-3">
      <h1 class="text-2xl font-semibold tracking-tight text-foreground">Users</h1>
      <div class="flex flex-wrap items-center gap-2">
        @if (provider()?.canManageAuthentication) {
        <a [routerLink]="authenticationLink" class="bb-btn"><bb-icon name="key-round" [size]="14"></bb-icon>Authentication settings</a>
        <a [routerLink]="siteKeyLink" class="bb-btn"><bb-icon name="lock" [size]="14"></bb-icon>Site key</a>
        }
        @if (home.ready() && !home.editing()) {
        <button type="button" class="bb-btn" title="Arrange this page" (click)="home.customize()">
          <bb-icon name="pencil" [size]="14"></bb-icon>
          Customize
        </button>
        }
      </div>
    </div>
    @if (provider()?.authenticationSettingsOff) {
    <p class="mb-5 rounded-lg border border-border bg-muted/40 px-4 py-3 text-sm text-muted-foreground" role="note">
      Authentication settings, such as signing in with Active Directory, are turned off on this server. Whoever runs the server
      turns them on with <code class="font-mono text-xs">baobab.security.authentication.ad.settings-enabled=true</code>.
    </p>
    }
    <app-home-page #home class="block" appId="users" />
  </div>
</section>`
})
export class UsersHomeComponent {
  private readonly http = inject(HttpClient);
  protected readonly provider = signal<Provider | null>(null);
  protected readonly authenticationLink = ['/', DESK_ROUTE, 'authentication', 'directory'];
  protected readonly siteKeyLink = ['/', DESK_ROUTE, 'authentication', 'site-key'];

  constructor() {
    firstValueFrom(this.http.get<Provider>('/api/users/provider')).then(p => this.provider.set(p)).catch(() => undefined);
  }
}
