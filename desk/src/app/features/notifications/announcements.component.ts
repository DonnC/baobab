import { DatePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { BbEmptyState, BbIcon } from '@baobab/ui-angular';

import { BannerItem, BannerService } from '../../core/notifications/banner.service';
import { PopupService } from '../../core/notifications/popup.service';

type AnnouncementItem = BannerItem & { display?: string; needs_acknowledgement?: boolean; acknowledged_at?: string | null };

const PAGE_SIZE = 30;

/** The announcements sent to the signed-in person, newest first: showing ones, then ended ones. */
@Component({
  selector: 'app-announcements',
  imports: [DatePipe, BbIcon, BbEmptyState],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="flex-1 overflow-y-auto">
      <div class="mx-auto max-w-4xl px-8 py-8">
        <h1 class="mb-6 text-xl font-semibold tracking-tight text-foreground">Announcements</h1>
        @if (items(); as list) {
          @if (list.length) {
            <ul class="divide-y divide-border overflow-hidden rounded-lg border border-border bg-card">
              @for (item of list; track item.name) {
                <li class="flex items-start gap-3 px-4 py-3">
                  <bb-icon name="info" [size]="14" class="mt-1"
                    [class]="item.priority?.toUpperCase() === 'HIGH' ? 'text-amber-600' : 'text-sky-600'"></bb-icon>
                  <div class="min-w-0 flex-1">
                    <p class="text-sm font-medium text-foreground">{{ item.title }}</p>
                    @if (item.message && item.message !== item.title) {
                      <p class="mt-0.5 whitespace-pre-line text-sm text-muted-foreground">{{ item.message }}</p>
                    }
                    <p class="mt-1 text-xs text-muted-foreground">{{ item.created_at | date: 'medium' }}
                      @if (showing(item)) { · showing until {{ item.show_until | date: 'medium' }} } @else { · ended }
                      @if (item.acknowledged_at) { · you confirmed you read it {{ item.acknowledged_at | date: 'medium' }} }</p>
                  </div>
                  @if (showing(item) && item.needs_acknowledgement && !item.acknowledged_at) {
                    <button type="button" class="bb-btn bb-btn-primary" (click)="acknowledge(item)">I've read this</button>
                  } @else if (showing(item) && !item.read) {
                    <button type="button" class="bb-btn" (click)="close(item)">Close</button>
                  }
                </li>
              }
            </ul>
            @if (more()) {
              <button type="button" class="bb-btn mt-4" [disabled]="loading()" (click)="load()">Show more</button>
            }
          } @else {
            <bb-empty-state title="No announcements" message="Announcements sent to you appear here."></bb-empty-state>
          }
        }
      </div>
    </section>
  `
})
export class AnnouncementsComponent {
  private readonly http = inject(HttpClient);
  private readonly banners = inject(BannerService);
  private readonly popups = inject(PopupService);
  protected readonly items = signal<AnnouncementItem[] | null>(null);
  protected readonly more = signal(false);
  protected readonly loading = signal(false);
  private offset = 0;

  constructor() {
    void this.load();
  }

  protected load(): void {
    this.loading.set(true);
    this.http.get<{ items: AnnouncementItem[] }>('/api/notifications/inbox', {
      params: { announcements: true, limit: PAGE_SIZE, offset: this.offset }
    }).subscribe({
      next: page => {
        const items = page.items ?? [];
        this.offset += items.length;
        this.items.update(list => [...(list ?? []), ...items]);
        this.more.set(items.length === PAGE_SIZE);
        this.loading.set(false);
      },
      error: () => {
        this.items.update(list => list ?? []);
        this.loading.set(false);
      }
    });
  }

  protected showing(item: BannerItem): boolean {
    return !!item.show_until && new Date(item.show_until).getTime() > Date.now();
  }

  protected async acknowledge(item: AnnouncementItem): Promise<void> {
    await this.popups.acknowledge(item);
    const now = new Date().toISOString();
    this.items.update(list => (list ?? []).map(entry => entry.name === item.name ? { ...entry, read: true, acknowledged_at: now } : entry));
  }

  protected async close(item: BannerItem): Promise<void> {
    await this.banners.close(item);
    this.items.update(list => (list ?? []).map(entry => entry.name === item.name ? { ...entry, read: true } : entry));
  }
}
