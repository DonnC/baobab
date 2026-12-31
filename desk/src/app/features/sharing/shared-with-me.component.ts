import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { BbEmptyState, BbIcon } from '@baobab/ui-angular';

import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { buildFileContentPath } from '../../utils/constants/api-endpoints.const';
import { RecordSharingService, SharedRecord } from './record-sharing.service';

const PAGE_SIZE = 50;

/** Records other people shared with the signed-in user or a role they hold. */
@Component({
  selector: 'app-shared-with-me',
  imports: [DatePipe, RouterLink, BbIcon, BbEmptyState],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="flex-1 overflow-y-auto">
      <div class="mx-auto max-w-4xl px-8 py-8">
        <h1 class="mb-6 text-xl font-semibold tracking-tight text-foreground">Shared with me</h1>
        @if (records(); as list) {
          @if (list.length) {
            <ul class="divide-y divide-border overflow-hidden rounded-lg border border-border bg-card">
              @for (record of list; track record.documentType + record.name) {
                <li>
                  <!-- A shared file opens its content: the person it was shared with reads the file, not its File record. -->
                  <a [routerLink]="record.documentType === 'File' ? null : ['/', deskRoute, appRoute, record.documentType, record.name]"
                    [attr.href]="record.documentType === 'File' ? fileContent(record.name) : null"
                    [attr.target]="record.documentType === 'File' ? '_blank' : null" rel="noopener"
                    class="flex items-center gap-3 px-4 py-2.5 transition-colors hover:bg-accent">
                    <span class="min-w-0 flex-1">
                      <span class="block truncate text-sm font-medium text-foreground">{{ record.title }}</span>
                      <span class="block truncate text-xs text-muted-foreground">{{ record.documentLabel }}
                        @if (record.title !== record.name) { · {{ record.name }} } · {{ record.sharedBy }}</span>
                    </span>
                    @if (record.expiresAt) {
                      <span class="text-xs text-muted-foreground">Until {{ record.expiresAt | date: 'mediumDate' }}</span>
                    }
                    <bb-icon [name]="record.access === 'Edit' ? 'pencil' : 'eye'" [size]="14" class="text-muted-foreground"
                      [attr.title]="record.access === 'Edit' ? 'You can edit' : 'You can view'"></bb-icon>
                  </a>
                </li>
              }
            </ul>
            @if (more()) {
              <button type="button" (click)="load()" [disabled]="loading()"
                class="bb-btn mt-4">Show more</button>
            }
          } @else {
            <bb-empty-state title="Nothing shared with you yet" message="Records people share with you appear here."></bb-empty-state>
          }
        }
      </div>
    </section>
  `
})
export class SharedWithMeComponent {
  private readonly sharing = inject(RecordSharingService);
  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly fileContent = buildFileContentPath;
  protected readonly records = signal<SharedRecord[] | null>(null);
  protected readonly more = signal(false);
  protected readonly loading = signal(false);
  private offset = 0;

  constructor() {
    this.load();
  }

  protected load(): void {
    this.loading.set(true);
    this.sharing.sharedWithMe(PAGE_SIZE, this.offset).subscribe({
      next: page => {
        this.offset += PAGE_SIZE;
        const known = new Set((this.records() ?? []).map(record => `${record.documentType}:${record.name}`));
        this.records.update(list => [...(list ?? []), ...page.filter(record => !known.has(`${record.documentType}:${record.name}`))]);
        this.more.set(page.length === PAGE_SIZE);
        this.loading.set(false);
      },
      error: () => { this.records.update(list => list ?? []); this.loading.set(false); }
    });
  }
}
