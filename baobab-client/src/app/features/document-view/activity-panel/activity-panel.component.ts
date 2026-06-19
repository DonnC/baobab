import { formatDate } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { finalize } from 'rxjs';

import { RequestContextService } from '../../../core/auth/request-context.service';
import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { IconComponent } from '../../../shared/ui/icon/icon.component';
import { SYSTEM_DATE_TIME_FORMAT } from '../../../utils/constants/ui-shell.const';
import { ActivityItem } from '../document-view.facade';

export type ActivityTab = 'trail' | 'comments';

interface CommentRecord {
  id: string;
  content: string;
  createdBy: string;
  createdAt: string;
}

interface VersionRecord {
  id: string;
  changedBy: string;
  createdAt: string;
  changes: Array<{
    field: string;
    from: string;
    to: string;
  }>;
}

@Component({
  selector: 'app-activity-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, IconComponent],
  template: `
    @if (collapsed()) {
      <div class="sticky top-24 flex justify-end">
        <button type="button" (click)="onToggleCollapsed()"
          class="flex w-14 flex-col items-center gap-2 rounded-xl border border-slate-200 bg-white px-2 py-3 text-xs font-semibold uppercase tracking-[0.22em] text-slate-500 shadow-sm transition-colors hover:bg-slate-50 hover:text-slate-800">
          <app-icon name="panel-left" [size]="14"></app-icon>
          <span class="leading-none">Activity</span>
        </button>
      </div>
    } @else {
      <aside class="sticky top-24 self-start overflow-hidden rounded-xl border border-slate-200 bg-white shadow-sm">
        <div class="flex items-center border-b border-slate-200 px-4 py-3">
          <div class="grid min-w-0 flex-1 grid-cols-2 gap-1 rounded-[0.7rem] bg-slate-100 p-1">
            <button type="button" (click)="activeTab.set('trail')"
              [class]="activeTab() === 'trail'
                ? 'rounded-[0.65rem] bg-[#0f172a] px-3 py-2 text-sm font-medium text-white'
                : 'rounded-[0.65rem] px-3 py-2 text-sm font-medium text-slate-500'">
              Activity {{ activityItems().length }}
            </button>
            <button type="button" (click)="activeTab.set('comments')"
              [class]="activeTab() === 'comments'
                ? 'rounded-[0.65rem] bg-white px-3 py-2 text-sm font-medium text-slate-900'
                : 'rounded-[0.65rem] px-3 py-2 text-sm font-medium text-slate-500'">
              Comments {{ commentCount() }}
            </button>
          </div>

          <button type="button" (click)="onToggleCollapsed()"
            class="ml-3 inline-flex h-8 w-8 items-center justify-center rounded-[0.65rem] text-slate-400 transition-colors hover:bg-slate-100 hover:text-slate-700">
            <app-icon name="chevron-right" [size]="16"></app-icon>
          </button>
        </div>

        @if (activeTab() === 'trail') {
          <div class="px-4 py-4">
            <p class="text-[11px] font-medium uppercase tracking-[0.22em] text-slate-400">Audit Trail</p>
            <p class="mt-0.5 text-xs text-slate-400">Per-record activity</p>

            <div class="mt-4 border-l border-slate-200 pl-4">
              @for (item of activityItems(); track item.title + item.timestamp) {
                <article class="relative pb-5 pl-4 last:pb-0">
                  <span class="absolute -left-[1.35rem] top-1.5 h-2.5 w-2.5 rounded-full bg-slate-300"></span>
                  <p class="text-[11px] font-medium uppercase tracking-[0.22em] text-slate-400">{{ item.title }}</p>
                  <p class="mt-1 text-sm leading-5 text-slate-700">{{ item.detail }}</p>
                  @if (item.changes?.length) {
                    <div class="mt-3 space-y-2 rounded-md border border-slate-200 bg-slate-50 p-3">
                      @for (change of item.changes ?? []; track change.field) {
                        <div class="text-sm leading-5 text-slate-700">
                          <p class="font-medium text-slate-900">{{ change.field }}</p>
                          <p class="text-slate-500">{{ change.from }} -> {{ change.to }}</p>
                        </div>
                      }
                    </div>
                  }
                  <p class="mt-2 text-xs text-slate-400">{{ item.timestamp }}</p>
                </article>
              } @empty {
                <p class="py-4 text-sm text-slate-400">{{ loadingVersions() ? 'Loading activity...' : 'No activity yet.' }}</p>
              }
            </div>
          </div>
        }

        @if (activeTab() === 'comments') {
          <div class="flex flex-col gap-4 px-4 py-4">
            <div class="space-y-3">
              @for (comment of comments(); track comment.id) {
                <div class="rounded-md border border-slate-200 bg-slate-50 px-3 py-3">
                  <div class="flex items-center justify-between gap-2">
                    <span class="text-xs font-medium text-slate-700">{{ comment.createdBy }}</span>
                    <span class="text-[11px] text-slate-400">{{ comment.createdAt }}</span>
                  </div>
                  <p class="mt-1.5 text-sm leading-5 text-slate-600">{{ comment.content }}</p>
                </div>
              } @empty {
                <p class="py-2 text-sm text-slate-400">{{ loadingComments() ? 'Loading comments...' : 'No comments yet.' }}</p>
              }
            </div>

            @if (documentName()) {
              <div class="border-t border-slate-100 pt-4">
                <textarea [(ngModel)]="newComment" rows="3" placeholder="Add a comment..."
                  class="ui-textarea w-full text-sm"></textarea>
                <div class="mt-2 flex justify-end">
                  <button type="button" [disabled]="!newComment().trim() || submitting()" (click)="submitComment()"
                    class="inline-flex items-center gap-1.5 rounded-md bg-emerald-600 px-4 py-1.5 text-xs font-semibold text-white transition-colors hover:bg-emerald-700 disabled:cursor-not-allowed disabled:opacity-50">
                    <app-icon name="plus" [size]="12"></app-icon>
                    {{ submitting() ? 'Posting...' : 'Post Comment' }}
                  </button>
                </div>
              </div>
            }
          </div>
        }
      </aside>
    }
  `
})
export class ActivityPanelComponent {
  private readonly http = inject(BaobabHttpService);
  private readonly context = inject(RequestContextService);
  private readonly loadedKey = signal<string | null>(null);
  private readonly commentsRequestKey = signal<string | null>(null);
  private readonly versionsRequestKey = signal<string | null>(null);

  readonly items = input<ActivityItem[]>([]);
  readonly doctype = input<string | null>(null);
  readonly documentName = input<string | null>(null);
  readonly collapsed = input(false);
  readonly toggleCollapsed = output<void>();

  readonly activeTab = signal<ActivityTab>('trail');
  readonly comments = signal<CommentRecord[]>([]);
  readonly versions = signal<VersionRecord[]>([]);
  readonly loadingComments = signal(false);
  readonly loadingVersions = signal(false);
  readonly submitting = signal(false);
  readonly newComment = signal('');
  readonly commentCount = computed(() => this.comments().length);
  readonly activityItems = computed<ActivityItem[]>(() => {
    const versions = this.versions();
    return versions.length > 0
      ? versions.map(version => ({
          title: 'Updated',
          detail: `Changed by ${version.changedBy}.`,
          timestamp: version.createdAt,
          changes: version.changes
        }))
      : this.items();
  });

  constructor() {
    effect(() => {
      const doctype = this.doctype();
      const documentName = this.documentName();
      const key = doctype && documentName ? `${doctype}:${documentName}` : null;
      if (!key || this.loadedKey() === key) {
        return;
      }

      this.loadedKey.set(key);
      this.comments.set([]);
      this.versions.set([]);
      this.loadComments(String(doctype), String(documentName));
      this.loadVersions(String(doctype), String(documentName));
    });
  }

  protected onToggleCollapsed(): void {
    this.toggleCollapsed.emit();
  }

  submitComment(): void {
    const content = this.newComment().trim();
    const doctype = this.doctype();
    const documentName = this.documentName();
    if (!content || !doctype || !documentName) {
      return;
    }

    this.submitting.set(true);
    this.http
      .createDocument('Comment', {
        comment_type: 'Comment',
        reference_doctype: doctype,
        reference_id: documentName,
        comment_by: this.context.actor(),
        content
      })
      .pipe(finalize(() => this.submitting.set(false)))
      .subscribe({
        next: saved => {
          this.comments.update(current => [
            {
              id: String(saved['id'] ?? saved['name'] ?? Date.now()),
              content,
              createdBy: this.context.actor(),
              createdAt: 'Just now'
            },
            ...current
          ]);
          this.newComment.set('');
        }
      });
  }

  private loadComments(doctype: string, documentName: string): void {
    const requestKey = `${doctype}:${documentName}`;
    this.commentsRequestKey.set(requestKey);
    this.loadingComments.set(true);
    this.http
      .getList('Comment', { reference_doctype: doctype, reference_id: documentName })
      .pipe(finalize(() => this.loadingComments.set(false)))
      .subscribe({
        next: records => {
          if (this.commentsRequestKey() !== requestKey) {
            return;
          }
          this.comments.set(
            records.map(record => ({
              id: String(record['id'] ?? record['name']),
              content: String(record['content'] ?? ''),
              createdBy: String(record['comment_by'] ?? 'Unknown'),
              createdAt: this.toDisplayDate(record['created_at'])
            }))
          );
        }
      });
  }

  private loadVersions(doctype: string, documentName: string): void {
    const requestKey = `${doctype}:${documentName}`;
    this.versionsRequestKey.set(requestKey);
    this.loadingVersions.set(true);
    this.http
      .getList('Version', { ref_doctype: doctype, ref_id: documentName })
      .pipe(finalize(() => this.loadingVersions.set(false)))
      .subscribe({
        next: records => {
          if (this.versionsRequestKey() !== requestKey) {
            return;
          }
          this.versions.set(
            records.map(record => ({
              id: String(record['id'] ?? record['name']),
              changedBy: String(record['changed_by'] ?? 'Unknown'),
              createdAt: this.toDisplayDate(record['created_at']),
              changes: this.normalizeChanges(record['changes'])
            }))
          );
        }
      });
  }

  private normalizeChanges(value: unknown): VersionRecord['changes'] {
    if (!value || typeof value !== 'object') {
      return [];
    }

    return Object.entries(value as Record<string, unknown>).map(([field, change]) => {
      const source = typeof change === 'object' && change !== null ? (change as Record<string, unknown>) : {};
      return {
        field,
        from: String(source['old'] ?? source['from'] ?? '--'),
        to: String(source['new'] ?? source['to'] ?? '--')
      };
    });
  }

  private toDisplayDate(value: unknown): string {
    if (typeof value !== 'string' || Number.isNaN(Date.parse(value))) {
      return String(value ?? '');
    }

    return formatDate(value, SYSTEM_DATE_TIME_FORMAT, 'en-GB');
  }
}
