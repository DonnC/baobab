import { HttpClient } from '@angular/common/http';
import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { filter, firstValueFrom } from 'rxjs';

import { RealtimeService } from '../realtime/realtime.service';
import { silentHttpContext } from '../interceptors/http-context-tokens';
import { DEFAULT_REGIONAL_FORMAT, setRegionalFormat } from '../../utils/helpers/regional-format';

/** What GET /api/system/settings returns: only what every signed-in person's screens need. */
export interface WorkspaceSettingsView {
  regional: { time_zone: string; date_format: string; date_pattern: string; time_pattern: string; first_day_of_week: number;
    number_format: string; currency: string; currency_precision: number };
  notice: { announcement?: { message: string; level: 'Info' | 'Warning'; until: string | null }; maintenance: boolean; maintenance_message: string };
  files: { max_upload_bytes: number; blocked_types: string[] };
}

/**
 * The workspace's System Settings for Desk: loaded once after signing in, and again when someone saves them (the
 * realtime change hint), so open screens pick up a new date format or announcement without signing in again.
 */
@Injectable({ providedIn: 'root' })
export class WorkspaceSettingsService {
  private readonly http = inject(HttpClient);
  private readonly realtime = inject(RealtimeService);
  readonly settings = signal<WorkspaceSettingsView | null>(null);
  readonly notice = computed(() => this.settings()?.notice ?? null);
  readonly timeZone = computed(() => this.settings()?.regional.time_zone || undefined);

  constructor() {
    this.realtime.documentEvents$.pipe(
      filter(event => event.documentType === 'SystemSettings'),
      takeUntilDestroyed(inject(DestroyRef))
    ).subscribe(() => void this.load());
  }

  async load(): Promise<void> {
    try {
      const view = await firstValueFrom(this.http.get<WorkspaceSettingsView>('/api/system/settings', { context: silentHttpContext() }));
      this.settings.set(view);
      setRegionalFormat({
        timeZone: view.regional.time_zone, datePattern: view.regional.date_pattern || DEFAULT_REGIONAL_FORMAT.datePattern,
        timePattern: view.regional.time_pattern || DEFAULT_REGIONAL_FORMAT.timePattern,
        numberFormat: view.regional.number_format || DEFAULT_REGIONAL_FORMAT.numberFormat,
        currencyPrecision: view.regional.currency_precision ?? DEFAULT_REGIONAL_FORMAT.currencyPrecision
      });
    } catch {
      // Signed out or the server is busy: Desk keeps the formats it has.
    }
  }
}
