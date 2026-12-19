import { HttpClient } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

const PREFERENCES_PATH = '/api/notifications/preferences';

/** A muted event on a channel type; an empty event means every event. */
export interface MutedPair {
  event: string;
  channel_type: string;
}

export interface PreferenceEvent {
  name: string;
  label: string;
  mandatory: boolean;
}

export interface NotificationPreferences {
  events: PreferenceEvent[];
  channel_types: string[];
  /** Each channel type's name, from its provider on the server. */
  channel_labels?: Record<string, string>;
  muted: MutedPair[];
}

/** Whether a cell is muted directly, and whether a broader mute already covers it. */
export function cellState(muted: MutedPair[], event: string, channel: string): { on: boolean; locked: boolean } {
  const exact = muted.some(pair => pair.event === event && pair.channel_type === channel);
  const covered = event !== '' && muted.some(pair =>
    (pair.event === '' && pair.channel_type === channel) || (pair.event === event && pair.channel_type === ''));
  return { on: !exact && !covered, locked: covered };
}

/** Flips one exact pair. */
export function toggled(muted: MutedPair[], event: string, channel: string): MutedPair[] {
  const rest = muted.filter(pair => !(pair.event === event && pair.channel_type === channel));
  return rest.length === muted.length ? [...muted, { event, channel_type: channel }] : rest;
}

/** The signed-in person's mutes. Each change is saved at once. */
@Injectable({ providedIn: 'root' })
export class NotificationPreferencesService {
  private readonly http = inject(HttpClient);
  readonly preferences = signal<NotificationPreferences | null>(null);
  readonly saving = signal(false);

  async load(): Promise<void> {
    this.preferences.set(await firstValueFrom(this.http.get<NotificationPreferences>(PREFERENCES_PATH)));
  }

  async toggle(event: string, channel: string): Promise<void> {
    const current = this.preferences();
    if (!current || this.saving()) return;
    this.saving.set(true);
    try {
      this.preferences.set(await firstValueFrom(this.http.put<NotificationPreferences>(PREFERENCES_PATH,
        { muted: toggled(current.muted, event, channel) })));
    } finally {
      this.saving.set(false);
    }
  }
}
