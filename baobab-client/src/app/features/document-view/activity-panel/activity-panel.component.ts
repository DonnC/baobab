import { ChangeDetectionStrategy, Component, computed, inject, input, OnInit, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { finalize } from 'rxjs';

import { RequestContextService } from '../../../core/auth/request-context.service';
import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { IconComponent } from '../../../shared/ui/icon/icon.component';
import { ActivityItem } from '../document-view.facade';

export type ActivityTab = 'trail' | 'comments';

interface CommentRecord {
  id: string;
  content: string;
  created_by: string;
  created_at: string;
}

@Component({
  selector: 'app-activity-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, IconComponent],
  template: `
    @if (collapsed()) {
      <div class="flex justify-end">
        <button type="button" (click)="onToggleCollapsed()"
          class="inline-flex items-center gap-2 rounded-[0.7rem] border border-slate-200 bg-white px-3 py-2 text-sm font-medium text-slate-700 shadow-sm">
          <app-icon name="panel-left" [size]="14"></app-icon>
          <span>Activity</span>
        </button>
      </div>
    } @else {
      <aside class="self-start overflow-hidden rounded-lg border border-slate-200 bg-white shadow-sm">
        <div class="flex items-center border-b border-slate-200 px-4 py-3">
          <div class="grid min-w-0 flex-1 grid-cols-2 gap-1 rounded-[0.7rem] bg-slate-100 p-1">
            <button type="button" (click)="activeTab.set('trail')"
              [class]="activeTab() === 'trail'
                ? 'rounded-[0.65rem] bg-[#0f172a] px-3 py-2 text-sm font-medium text-white'
                : 'rounded-[0.65rem] px-3 py-2 text-sm font-medium text-slate-500'">
              Activity {{ items().length }}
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
            <p class="mt-0.5 text-xs text-slate-400">System-generated events</p>

            <div class="mt-4 border-l border-slate-200 pl-4">
              @for (item of items(); track item.title + item.timestamp) {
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
                <p class="py-4 text-sm text-slate-400">No activity yet.</p>
              }
            </div>
          </div>
        }

        @if (activeTab() === 'comments') {
          <div class="flex flex-col gap-4 px-4 py-4">
            <div class="space-y-3">
              @for (c of comments(); track c.id) {
                <div class="rounded-md border border-slate-200 bg-slate-50 px-3 py-3">
                  <div class="flex items-center justify-between gap-2">
                    <span class="text-xs font-medium text-slate-700">{{ c.created_by }}</span>
                    <span class="text-[11px] text-slate-400">{{ c.created_at }}</span>
                  </div>
                  <p class="mt-1.5 text-sm leading-5 text-slate-600">{{ c.content }}</p>
                </div>
              } @empty {
                <p class="py-2 text-sm text-slate-400">{{ loadingComments() ? 'Loading comments...' : 'No comments yet.' }}</p>
              }
            </div>

            @if (documentId()) {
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
export class ActivityPanelComponent implements OnInit {
  private readonly http = inject(BaobabHttpService);
  private readonly context = inject(RequestContextService);

  readonly items = input<ActivityItem[]>([]);
  readonly doctype = input<string | null>(null);
  readonly documentId = input<string | number | null>(null);
  readonly collapsed = input(false);
  readonly toggleCollapsed = output<void>();

  readonly activeTab = signal<ActivityTab>('trail');
  readonly comments = signal<CommentRecord[]>([]);
  readonly loadingComments = signal(false);
  readonly submitting = signal(false);
  readonly newComment = signal('');
  readonly commentCount = computed(() => this.comments().length);

  ngOnInit(): void {
    const id = this.documentId();
    const dt = this.doctype();
    if (id && dt) {
      this.loadComments(dt, String(id));
    }
  }

  protected onToggleCollapsed(): void {
    this.toggleCollapsed.emit();
  }

  submitComment(): void {
    const content = this.newComment().trim();
    const dt = this.doctype();
    const id = this.documentId();
    if (!content || !dt || !id) return;

    this.submitting.set(true);
    const payload = {
      content,
      reference_doctype: dt,
      reference_name: String(id),
      created_by: this.context.actor()
    };

    this.http
      .createDocument('Comment', payload)
      .pipe(finalize(() => this.submitting.set(false)))
      .subscribe({
        next: saved => {
          const record: CommentRecord = {
            id: String(saved['id'] ?? saved['name'] ?? Date.now()),
            content,
            created_by: this.context.actor(),
            created_at: 'Just now'
          };
          this.comments.update(list => [record, ...list]);
          this.newComment.set('');
        }
      });
  }

  private loadComments(doctype: string, name: string): void {
    this.loadingComments.set(true);
    this.http
      .getList('Comment', { reference_doctype: doctype, reference_name: name })
      .pipe(finalize(() => this.loadingComments.set(false)))
      .subscribe({
        next: records => {
          this.comments.set(
            records.map(r => ({
              id: String(r['id'] ?? r['name']),
              content: String(r['content'] ?? ''),
              created_by: String(r['created_by'] ?? 'Unknown'),
              created_at: String(r['created_at'] ?? '')
            }))
          );
        }
      });
  }
}
