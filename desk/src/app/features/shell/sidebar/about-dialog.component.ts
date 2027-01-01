import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { BbDialog } from '@baobab/ui-angular';
import { firstValueFrom } from 'rxjs';
import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { BaobabAppSummary } from '../../../data-access/models/baobab-api.models';
import { RequestContextService } from '../../../core/auth/request-context.service';

/** About Baobab: the framework version, the apps this person can open with theirs, and where to read more. */
@Component({
  selector: 'app-about-dialog', imports: [BbDialog], changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bb-dialog #dialog title="About Baobab" (closed)="closed.emit()">
      <div class="space-y-5 text-sm">
        <dl class="grid grid-cols-[8rem_1fr] gap-y-1.5">
          <dt class="text-muted-foreground">Version</dt><dd>{{ version() }}</dd>
          <dt class="text-muted-foreground">Workspace</dt><dd>{{ context.tenantId() }}</dd>
          <dt class="text-muted-foreground">Server</dt><dd>{{ connected() ? 'Connected' : 'Offline' }}</dd>
        </dl>
        <section>
          <h3 class="mb-2 text-xs font-medium text-muted-foreground">Apps</h3>
          @if (apps() === null) { <p class="text-muted-foreground">Loading…</p> }
          @else if (!apps()!.length) { <p class="text-muted-foreground">No apps.</p> }
          @else {
          <ul class="divide-y divide-border rounded-lg border border-border">
            @for (app of apps(); track app.appId) {
            <li class="flex justify-between px-3 py-1.5"><span>{{ app.appLabel || app.appName }}</span><span class="text-muted-foreground">{{ app.version }}</span></li>
            }
          </ul>
          }
        </section>
        <p class="flex gap-4 text-xs">
          <a class="text-brand hover:underline" href="https://docs.page/DonnC/baobab" target="_blank" rel="noopener">Documentation</a>
          <a class="text-brand hover:underline" href="https://github.com/DonnC/baobab" target="_blank" rel="noopener">Source code</a>
          <span class="text-muted-foreground">MIT license</span>
        </p>
      </div>
      <button type="button" bbDialogActions (click)="dialog.close()" class="bb-btn bb-btn-primary">Close</button>
    </bb-dialog>`
})
export class AboutDialogComponent {
  readonly version = input('');
  readonly connected = input(false);
  readonly closed = output<void>();
  protected readonly context = inject(RequestContextService);
  protected readonly apps = signal<BaobabAppSummary[] | null>(null);
  private readonly http = inject(BaobabHttpService);

  constructor() {
    // Asked for when About opens, not with Desk: at most 100 apps, those this person can open.
    firstValueFrom(this.http.getApps(100)).then(apps => this.apps.set(apps), () => this.apps.set([]));
  }
}
