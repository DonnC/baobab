import {
  ChangeDetectionStrategy,
  Component,
  inject,
  input,
  OnInit,
  signal,
  computed
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { finalize } from 'rxjs';

import { ActivityItem } from '../document-view.facade';
import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { RequestContextService } from '../../../core/auth/request-context.service';
import { IconComponent } from '../../../shared/ui/icon/icon.component';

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
    <aside class="flex flex-col gap-0 self-start rounded-[1.5rem] border border-slate-200 bg-white shadow-sm overflow-hidden">
      <!-- Tabs -->
      <div class="grid grid-cols-2 gap-1.5 bg-slate-50 p-1.5">
        <button type="button"
          (click)="activeTab.set('trail')"
          [class]="activeTab() === 'trail'
            ? 'rounded-xl bg-white px-3 py-2 text-sm font-semibold text-slate-900 shadow-sm'
            : 'rounded-xl px-3 py-2 text-sm font-semibold text-slate-500 hover:text-slate-800 transition-colors'">
          Audit Trail
        </button>
        <button type="button"
          (click)="activeTab.set('comments')"
          [class]="activeTab() === 'comments'
            ? 'rounded-xl bg-white px-3 py-2 text-sm font-semibold text-slate-900 shadow-sm'
            : 'rounded-xl px-3 py-2 text-sm font-semibold text-slate-500 hover:text-slate-800 transition-colors'">
          Comments {{ comments().length > 0 ? '(' + comments().length + ')' : '' }}
        </button>
      </div>

      <!-- Trail tab -->
      @if (activeTab() === 'trail') {
        <div class="p-4">
          <p class="text-xs font-semibold uppercase tracking-[0.22em] text-slate-400">Audit Trail</p>
          <p class="mt-0.5 text-xs text-slate-400">System-generated events</p>

          <div class="mt-4 border-l border-slate-200 pl-4">
            @for (item of items(); track item.title + item.timestamp) {
              <article class="relative pb-5 pl-4">
                <span class="absolute -left-[1.57rem] top-1 flex h-6 w-6 items-center justify-center rounded-full bg-slate-100">
                  <app-icon name="circle" [size]="8"></app-icon>
                </span>
                <p class="text-xs font-semibold uppercase tracking-[0.14em] text-slate-400">{{ item.title }}</p>
                <p class="mt-1 text-sm leading-5 text-slate-600">{{ item.detail }}</p>
                <p class="mt-1 text-xs text-slate-400">{{ item.timestamp }}</p>
              </article>
            } @empty {
              <p class="py-4 text-sm text-slate-400">No audit events yet.</p>
            }
          </div>
        </div>
      }

      <!-- Comments tab -->
      @if (activeTab() === 'comments') {
        <div class="flex flex-col gap-4 p-4">
          <!-- Comment list -->
          <div class="space-y-3">
            @for (c of comments(); track c.id) {
              <div class="rounded-xl border border-slate-100 bg-slate-50 px-3 py-3">
                <div class="flex items-center justify-between gap-2">
                  <span class="text-xs font-semibold text-slate-700">{{ c.created_by }}</span>
                  <span class="text-[11px] text-slate-400">{{ c.created_at }}</span>
                </div>
                <p class="mt-1.5 text-sm leading-5 text-slate-600">{{ c.content }}</p>
              </div>
            } @empty {
              @if (loadingComments()) {
                <p class="py-2 text-sm text-slate-400">Loading comments...</p>
              } @else {
                <p class="py-2 text-sm text-slate-400">No comments yet. Be the first to add one.</p>
              }
            }
          </div>

          <!-- Add comment form — only for saved documents -->
          @if (documentId()) {
            <div class="border-t border-slate-100 pt-4">
              <textarea
                [(ngModel)]="newComment"
                rows="3"
                placeholder="Add a comment..."
                class="ui-textarea w-full text-sm"></textarea>
              <div class="mt-2 flex justify-end">
                <button
                  type="button"
                  [disabled]="!newComment().trim() || submitting()"
                  (click)="submitComment()"
                  class="inline-flex items-center gap-1.5 rounded-lg bg-emerald-600 px-4 py-1.5 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-50 disabled:cursor-not-allowed transition-colors">
                  <app-icon name="plus" [size]="12"></app-icon>
                  {{ submitting() ? 'Posting...' : 'Post Comment' }}
                </button>
              </div>
            </div>
          } @else {
            <p class="rounded-xl border border-dashed border-slate-200 px-4 py-3 text-xs text-slate-400 text-center">
              Save the document first to enable comments.
            </p>
          }
        </div>
      }
    </aside>
  `
})
export class ActivityPanelComponent implements OnInit {
  private readonly http = inject(BaobabHttpService);
  private readonly context = inject(RequestContextService);

  readonly items = input<ActivityItem[]>([]);
  readonly doctype = input<string | null>(null);
  readonly documentId = input<string | number | null>(null);

  readonly activeTab = signal<ActivityTab>('trail');
  readonly comments = signal<CommentRecord[]>([]);
  readonly loadingComments = signal(false);
  readonly submitting = signal(false);
  readonly newComment = signal('');

  ngOnInit(): void {
    // Whenever the component is initialized with a saved documentId, load comments.
    const id = this.documentId();
    const dt = this.doctype();
    if (id && dt) {
      this.loadComments(dt, String(id));
    }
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
        next: (saved) => {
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
        next: (records) => {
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
