import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';

import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { Datetime } from '../../shared/ui/datetime/datetime';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import { EXCEPTION_LOG } from '../../utils/constants/exception-log.const';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { AUDIT_EVENT } from '../audit/audit.service';

interface Trace {
  reference: string;
  /** What an error code means, when that is what was searched for. */
  code?: { code: string; meaning: string; advice: string } | null;
  exceptions: BaobabDocument[];
  activity: BaobabDocument[];
}

/** The exceptions and activity behind a reference someone was shown. */
@Component({
  selector: 'app-trace',
  imports: [RouterLink, Datetime, StatusBadgeComponent],
  templateUrl: './trace.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex min-h-0 flex-1 flex-col overflow-auto' }
})
export class TraceComponent {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  readonly query = signal('');
  readonly trace = signal<Trace | null>(null);
  readonly busy = signal(false);
  readonly error = signal('');
  private version = 0;

  constructor() {
    this.route.queryParamMap.pipe(takeUntilDestroyed()).subscribe(params => {
      this.query.set(params.get('ref') ?? '');
      void this.load();
    });
    inject(DestroyRef).onDestroy(() => ++this.version);
  }

  search(text: string): void {
    if (text.trim() === this.query()) void this.load();
    else void this.router.navigate([], { relativeTo: this.route, queryParams: { ref: text.trim() || null } });
  }

  async load(): Promise<void> {
    const version = ++this.version;
    this.error.set('');
    this.trace.set(null);
    if (!this.query()) return;
    this.busy.set(true);
    try {
      const trace = await firstValueFrom(this.http.get<Trace>('/api/trace',
        { params: { reference: this.query() }, context: silentHttpContext() }));
      if (version === this.version) this.trace.set(trace);
    } catch (failure: unknown) {
      if (version !== this.version) return;
      this.error.set((failure as { status?: number })?.status === 403
        ? 'You do not have access to exceptions or activity.' : 'Could not search. Try again.');
    } finally {
      if (version === this.version) this.busy.set(false);
    }
  }

  text(record: BaobabDocument, key: string): string {
    return String(record[key] ?? '');
  }

  exceptionLink(entry: BaobabDocument): string[] {
    return ['/', DESK_ROUTE, APP_ROUTE, EXCEPTION_LOG, this.text(entry, 'name')];
  }

  activityLink(event: BaobabDocument): string[] {
    return ['/', DESK_ROUTE, APP_ROUTE, AUDIT_EVENT, this.text(event, 'name')];
  }

  what(event: BaobabDocument): string {
    return [this.text(event, 'http_method'), this.text(event, 'request_path')].filter(Boolean).join(' ')
      || [this.text(event, 'reference_type'), this.text(event, 'reference_name')].filter(Boolean).join(' ');
  }

  tone(outcome: string): 'danger' | 'warning' | 'success' | 'neutral' {
    return outcome === 'FAILED' ? 'danger' : outcome === 'DENIED' ? 'warning' : outcome === 'COMPLETED' ? 'success' : 'neutral';
  }
}
