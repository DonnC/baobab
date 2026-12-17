import { Tab, TabList, TabPanel, Tabs } from '@angular/aria/tabs';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { RealtimeService, VERSION_RECORDED_CATEGORY } from '../../../core/realtime/realtime.service';
import { APP_ROUTE, DESK_ROUTE, TIMELINE_ROUTE } from '../../../utils/constants/routes.const';
import { encodeFilters } from '../../../utils/helpers/list-filter.helper';
import { finalize, forkJoin } from 'rxjs';

import { RequestContextService } from '../../../core/auth/request-context.service';
import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { IconComponent } from '../../../shared/ui/icon/icon.component';
import { Datetime } from '../../../shared/ui/datetime/datetime';
import { OverlayManagerService } from '../../../shared/ui/dialog/overlay-manager.service';
import { buildFileContentPath } from '../../../utils/constants/api-endpoints.const';
import { CLIENT_SCRIPT_DOCUMENT_TYPE, CLIENT_SCRIPT_SCRIPT_FIELD } from '../../../utils/constants/document-fields.const';
import {
  buildCodeDiff,
  CodeDiffLine,
  formatVersionChangeValue,
  normalizeVersionChangesPayload
} from '../../../utils/helpers/version-changes.helper';
import { initials } from '../../../utils/helpers/initials.helper';
import { ActivityItem } from '../document-view.facade';
import { AutomationService } from '../../automation/automation.service';
import { AuditService } from '../../audit/audit.service';
import { BaobabDocument } from '../../../data-access/models/baobab-api.models';
import { MentionInputComponent } from '../../mentions/mention-input.component';
import { MentionTextComponent } from '../../mentions/mention-text.component';
import { DocumentAutomationComponent } from '../../automation/document-automation.component';

export type ActivityTab = 'trail' | 'comments' | 'automation';

interface CommentRecord {
  id: string;
  content: string;
  createdBy: string;
  createdAt: string;
  attachments: Array<{
    id: string;
    label: string;
    href: string;
  }>;
}

interface VersionRecord {
  id: string;
  changedBy: string;
  createdAt: string;
  changes: Array<{
    field: string;
    from: string;
    to: string;
    codeDiff?: CodeDiffLine[];
  }>;
}

@Component({
  selector: 'app-activity-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [Tab, TabList, TabPanel, Tabs, RouterLink, IconComponent, Datetime, DocumentAutomationComponent, MentionInputComponent, MentionTextComponent],
  template: `
    @if (collapsed()) {
      <div class="h-full w-3 shrink-0 border-l border-border bg-card"></div>
    } @else {
      <aside ngTabs class="flex h-full w-80 shrink-0 flex-col overflow-hidden border-l border-border bg-card">
        <div class="flex shrink-0 items-center gap-3 border-b border-border px-4 py-2.5">
          <div ngTabList class="flex items-center gap-3" aria-label="Activity and comments" [selectedTab]="activeTab()" (selectedTabChange)="activeTab.set($any($event))">
            <button type="button" ngTab value="trail"
              [class]="activeTab() === 'trail'
                ? 'flex items-center gap-1.5 rounded-md bg-accent px-2 py-1 text-xs font-medium text-foreground'
                : 'flex items-center gap-1.5 rounded-md px-2 py-1 text-xs font-medium text-muted-foreground hover:text-foreground'">
              Activity
            </button>
            <button type="button" ngTab value="comments"
              [class]="activeTab() === 'comments'
                ? 'flex items-center gap-1.5 rounded-md bg-accent px-2 py-1 text-xs font-medium text-foreground'
                : 'flex items-center gap-1.5 rounded-md px-2 py-1 text-xs font-medium text-muted-foreground hover:text-foreground'">
              Comments@if (comments().length > 0) { <span class="rounded-full bg-muted px-1.5 text-[10px] text-muted-foreground">{{ comments().length }}</span> }
            </button>
            @if (automation.access().read) {
            <button type="button" ngTab value="automation" title="Bot runs on this record" aria-label="Bot runs"
              [class]="activeTab() === 'automation'
                ? 'flex items-center gap-1.5 rounded-md bg-accent px-2 py-1 text-xs font-medium text-foreground'
                : 'flex items-center gap-1.5 rounded-md px-2 py-1 text-xs font-medium text-muted-foreground hover:text-foreground'">
              <app-icon name="bot" [size]="14"></app-icon>
            </button>
            }
          </div>
            @if (timeline(); as params) {
            <a [routerLink]="timelineLink" [queryParams]="params" title="Timeline" aria-label="Timeline"
              class="ml-auto flex h-7 w-7 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground">
              <app-icon name="play" [size]="14"></app-icon>
            </a>
            }
            <button type="button" (click)="refreshActiveTab()" [disabled]="activeTabLoading()" [class.ml-auto]="!timeline()"
              class="flex h-7 w-7 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground disabled:cursor-not-allowed disabled:opacity-40"
              title="Refresh">
              <app-icon name="refresh-cw" [size]="14"></app-icon>
            </button>
        </div>

        <div ngTabPanel [value]="activeTab()" class="flex min-h-0 flex-1 flex-col">
        @if (activeTab() === 'trail') {
          <div class="flex-1 overflow-y-auto divide-y divide-border">
              @for (item of activityItems(); track item.id ?? item.title + item.timestamp) {
                <article class="px-4 py-3">
                  <div class="flex items-start gap-2.5">
                    <div class="mt-0.5 flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-brand-muted text-[9px] font-bold text-brand">
                      @if (item.actor) { {{ initials(item.actor) }} } @else { <app-icon name="plus" [size]="12"></app-icon> }
                    </div>
                    <div class="min-w-0 flex-1">
                      <div class="mb-1.5 flex flex-wrap items-baseline gap-1.5">
                        <span class="text-[11px] font-semibold text-foreground">{{ item.title }}</span>
                        <span class="text-[10px] text-muted-foreground">&middot; <app-datetime [value]="item.timestamp" /></span>
                      </div>
                      @if (item.detail) {
                      <p class="text-xs leading-relaxed text-muted-foreground">{{ item.detail }}</p>
                      }
                  @if (item.changes?.length) {
                    <div class="mt-2 space-y-2 text-[10px] leading-relaxed">
                      @for (change of item.changes ?? []; track change.field) {
                        @if (change.codeDiff?.length) {
                        <div class="overflow-hidden rounded-md border border-border/70 bg-[#0f172a]">
                          <div class="flex items-center justify-between border-b border-white/10 px-2 py-1.5">
                            <span class="font-semibold tracking-wide text-slate-300">{{ fieldLabel(change.field) }}</span>
                            <span class="rounded-md border border-white/10 px-1.5 py-0.5 font-mono text-[9px] uppercase tracking-widest text-muted-foreground">code diff</span>
                          </div>
                          <div class="max-h-72 overflow-auto py-1 font-mono text-[10px] leading-4">
                            @for (line of change.codeDiff; track $index) {
                            <div class="grid grid-cols-[2.25rem_1rem_minmax(0,1fr)] px-2"
                              [class.bg-emerald-950]="line.type === 'added'"
                              [class.text-emerald-200]="line.type === 'added'"
                              [class.bg-rose-950]="line.type === 'removed'"
                              [class.text-rose-200]="line.type === 'removed'"
                              [class.bg-slate-800]="line.type === 'unchanged' && line.lineNumber === null"
                              [class.text-muted-foreground]="line.type === 'unchanged' && line.lineNumber === null"
                              [class.text-slate-300]="line.type === 'unchanged' && line.lineNumber !== null">
                              <span class="select-none text-right opacity-60">{{ line.lineNumber ?? '' }}</span>
                              <span class="select-none text-center">{{ codeDiffPrefix(line) }}</span>
                              <code class="whitespace-pre-wrap break-words">{{ line.content || ' ' }}</code>
                            </div>
                            }
                          </div>
                        </div>
                        } @else {
                        <div class="rounded-md border border-border/70 bg-muted/40 p-2">
                          <p class="mb-1 font-semibold text-muted-foreground">{{ fieldLabel(change.field) }}</p>
                          <div class="space-y-1 font-mono">
                            <div class="text-destructive line-through decoration-rose-300">{{ display(change.field, change.from) }}</div>
                            <div class="text-brand">+ {{ display(change.field, change.to) }}</div>
                          </div>
                        </div>
                        }
                      }
                    </div>
                  }
                    </div>
                  </div>
                </article>
              } @empty {
                <p class="px-4 py-6 text-sm text-muted-foreground">{{ loadingVersions() ? 'Loading activity...' : changesError() || 'No field changes recorded.' }}</p>
              }
          </div>
        }

        @if (activeTab() === 'trail') {
          @if (hasMoreVersions()) {
            <div class="border-t border-border px-4 py-3 text-xs">
              <a [routerLink]="versionsLink" [queryParams]="versionsQuery()" class="font-medium text-brand hover:underline">View more field changes</a>
            </div>
          }
        }

        @if (activeTab() === 'automation') {
          <app-document-automation [documentType]="documentType()" [documentName]="documentName() ?? documentId()"
            [refresh]="automationRefresh()"></app-document-automation>
        }

        @if (activeTab() === 'comments') {
          <div class="flex flex-1 flex-col gap-4 overflow-y-auto p-4">
            <div class="space-y-3">
              @for (comment of comments(); track comment.id) {
                <div class="flex gap-2.5">
                  <div class="mt-0.5 flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-brand-muted text-[9px] font-bold text-brand">
                    {{ initials(comment.createdBy) }}
                  </div>
                  <div class="flex-1">
                    <div class="mb-1 flex items-baseline gap-2">
                      <span class="text-[11px] font-semibold text-foreground">{{ comment.createdBy }}</span>
                      <span class="text-[10px] text-muted-foreground"><app-datetime [value]="comment.createdAt" /></span>
                    </div>
                    <app-mention-text class="block whitespace-pre-wrap break-words text-xs leading-relaxed text-foreground" [text]="comment.content" />
                    @if (comment.attachments.length > 0) {
                    <div class="mt-2 flex flex-wrap gap-2">
                      @for (attachment of comment.attachments; track attachment.id) {
                      <a [href]="attachment.href" target="_blank"
                        class="inline-flex items-center gap-1 rounded-md border border-border bg-muted px-2 py-1 text-[11px] text-foreground transition-colors hover:bg-accent">
                        <app-icon name="paperclip" [size]="12"></app-icon>
                        {{ attachment.label }}
                      </a>
                      }
                    </div>
                    }
                  </div>
                </div>
              } @empty {
                <p class="py-2 text-sm text-muted-foreground">{{ loadingComments() ? 'Loading comments...' : 'No comments yet.' }}</p>
              }
            </div>

            @if (documentName()) {
              <div class="rounded-md border border-border">
                <app-mention-input #composer [documentType]="documentType()!" [name]="documentName()!" [canShare]="canShare()"
                  [(text)]="newComment" placeholder="Add a comment, @ to mention" />
                @if (pendingFiles().length > 0) {
                <div class="border-t border-border px-3 py-2">
                  <p class="mb-1.5 text-[11px] text-muted-foreground">These files are sent with your comment when you post it.</p>
                  <div class="flex flex-wrap gap-2">
                    @for (file of pendingFiles(); track file.name + file.size) {
                    <span class="inline-flex items-center gap-1 rounded-md border border-border bg-muted px-2 py-1 text-[11px] text-muted-foreground">
                      <app-icon name="paperclip" [size]="12"></app-icon>
                      {{ file.name }}
                    </span>
                    }
                  </div>
                </div>
                }
                <div class="flex items-center justify-between border-t border-border bg-muted px-2 py-1.5">
                  <label title="Attach files to this comment"
                    class="flex h-6 cursor-pointer items-center gap-1 rounded-md px-1.5 text-[11px] text-muted-foreground hover:bg-accent hover:text-foreground">
                    <app-icon name="paperclip" [size]="14"></app-icon>
                    <span>Attach</span>
                    <input type="file" multiple class="hidden" (change)="queueAttachments($event)">
                  </label>
                  <button type="button" [disabled]="!newComment().trim() || submitting()" (click)="submitComment(composer.stored())"
                    class="rounded-md bg-primary px-2.5 py-1 text-[11px] font-semibold text-primary-foreground transition-colors hover:opacity-90 disabled:cursor-not-allowed disabled:opacity-50">
                    {{ submitting() ? 'Posting...' : 'Post comment' }}
                  </button>
                </div>
              </div>
            }
          </div>
        }
        </div>
      </aside>
    }
  `
})
export class ActivityPanelComponent {
  private readonly http = inject(BaobabHttpService);
  private readonly audit = inject(AuditService);
  private readonly realtime = inject(RealtimeService);
  private readonly destroy = inject(DestroyRef);
  readonly hasMoreVersions = signal(false);
  readonly changesError = signal('');
  readonly versionsLink = ['/', DESK_ROUTE, APP_ROUTE, 'Version'];
  readonly versionsQuery = computed(() => ({
    filters: encodeFilters([
      {field:'ref_type',op:'=',value:this.documentType() ?? ''},
      {field:'ref_id',op:'=',value:this.documentId() ?? this.documentName() ?? ''}
    ]), sort:'-created_at'
  }));
  protected readonly timelineLink = ['/', DESK_ROUTE, TIMELINE_ROUTE];
  private readonly replay = toSignal(this.audit.replay(), { initialValue: false });
  /** A user's timeline is what they did; any other record's is what happened to it. */
  protected readonly timeline = computed(() => {
    const type = this.documentType(), id = this.documentId();
    if (!this.replay() || !type || !id) return null;
    return type === 'User' ? { person: this.documentName() ?? id } : { type, id, name: this.documentName() ?? id };
  });
  private readonly context = inject(RequestContextService);
  private readonly overlay = inject(OverlayManagerService);
  protected readonly automation = inject(AutomationService);
  protected readonly automationRefresh = signal(0);
  private readonly loadedKey = signal<string | null>(null);
  private readonly commentsRequestKey = signal<string | null>(null);
  private readonly versionsRequestKey = signal<string | null>(null);
  private activityRequest = 0;
  private readonly commentsLoadedKey = signal<string | null>(null);
  private readonly versionsLoadedKey = signal<string | null>(null);

  readonly items = input<ActivityItem[]>([]);
  readonly documentType = input<string | null>(null);
  readonly documentName = input<string | null>(null);
  readonly documentId = input<string | null>(null);
  readonly collapsed = input(false);
  /** Field labels by field name, so changes read "End Date" rather than "end_date". */
  readonly fieldLabels = input<Record<string, string>>({});
  /** Link fields and the document each points to. */
  readonly linkTargets = input<Record<string, string>>({});
  /** Names of linked records, by "Document:id", fetched once each. */
  private readonly linkNames = signal<Record<string, string>>({});
  private readonly requestedLinks = new Set<string>();
  /** The user may share this record, so also with someone they mention. */
  readonly canShare = input(false);
  /** The tab to start on, as links from a notification ask for. */
  readonly openTab = input<ActivityTab | null>(null);
  readonly toggleCollapsed = output<void>();

  protected readonly initials = initials;
  readonly activeTab = signal<ActivityTab>('trail');
  readonly comments = signal<CommentRecord[]>([]);
  readonly versions = signal<VersionRecord[]>([]);
  readonly loadingComments = signal(false);
  readonly loadingVersions = signal(false);
  readonly submitting = signal(false);
  readonly newComment = signal('');
  readonly pendingFiles = signal<File[]>([]);
  // Changes newest first, then who created the record, which versions do not record.
  readonly activityItems = computed<ActivityItem[]>(() => {
    const versions = this.versions();
    const changes = [...versions]
      .sort((left, right) => right.createdAt.localeCompare(left.createdAt))
      .map((version): ActivityItem => ({
        id: 'version:'+version.id, title: version.changedBy, actor: version.changedBy, detail: 'Changed this record.', timestamp: version.createdAt,
        changes: version.changes, kind: 'changed'
      }));
    return changes;
  });
  protected readonly activeTabLoading = computed(() =>
    this.activeTab() === 'trail' ? this.loadingVersions() : this.loadingComments()
  );

  constructor() {
    this.realtime.documentEvents$.pipe(takeUntilDestroyed(this.destroy)).subscribe(event => {
      const type = this.documentType(), target = this.documentId() ?? this.documentName();
      const version = String(event.payload?.['version_id'] ?? '');
      if (!type || !target || event.category !== VERSION_RECORDED_CATEGORY || event.documentType !== type
          || String(event.payload?.['id'] ?? '') !== target || !version || this.collapsed()) return;
      const key = `${type}:${target}`;
      this.audit.version(type,target,version).pipe(takeUntilDestroyed(this.destroy)).subscribe({
        next: record => {
          if (`${this.documentType()}:${this.documentId() ?? this.documentName()}` !== key) return;
          this.mergeVersions([record]); this.resolveLinkNames();
        },
        error: () => {if (`${this.documentType()}:${this.documentId() ?? this.documentName()}` === key)
          this.changesError.set('Live field change unavailable. Refresh to retry.');}
      });
    });
    effect(() => {
      const tab = this.openTab();
      if (tab && this.documentName()) this.activeTab.set(tab);
    });
    effect(() => {
      const documentType = this.documentType();
      const target = this.documentId() ?? this.documentName();
      const key = documentType && target ? `${documentType}:${target}` : null;
      if (!key || this.loadedKey() === key) {
        return;
      }

      this.loadedKey.set(key);
      this.comments.set([]);
      this.versionsRequestKey.set(null);
      this.activityRequest++;
      this.versions.set([]);
      this.hasMoreVersions.set(false);
      this.commentsLoadedKey.set(null);
      this.versionsLoadedKey.set(null);
    });

    effect(() => {
      const documentType = this.documentType();
      const target = this.documentId() ?? this.documentName();
      const key = documentType && target ? `${documentType}:${target}` : null;
      if (!key || this.collapsed()) {
        return;
      }

      if (this.activeTab() === 'trail' && this.versionsLoadedKey() !== key) {
        this.versionsLoadedKey.set(key);
        this.loadVersions(String(documentType), String(target), this.documentName());
      }

      if (this.activeTab() === 'comments' && this.commentsLoadedKey() !== key) {
        this.commentsLoadedKey.set(key);
        this.loadComments(String(documentType), String(target), this.documentName());
      }
    });
  }

  protected onToggleCollapsed(): void {
    this.toggleCollapsed.emit();
  }

  protected refreshActiveTab(): void {
    const documentType = this.documentType();
    const target = this.documentId() ?? this.documentName();
    if (!documentType || !target) {
      return;
    }

    const key = `${documentType}:${target}`;
    if (this.activeTab() === 'automation') {
      this.automationRefresh.update(value => value + 1);
      return;
    }
    if (this.activeTab() === 'trail') {
      this.versionsLoadedKey.set(key);
      this.loadVersions(String(documentType), String(target), this.documentName());
      return;
    }

    this.commentsLoadedKey.set(key);
    this.loadComments(String(documentType), String(target), this.documentName());
  }

  submitComment(text: string): void {
    const content = text.trim();
    const documentType = this.documentType();
    const target = this.documentId() ?? this.documentName();
    if (!content || !documentType || !target) {
      return;
    }

    this.submitting.set(true);
    this.http
      .createDocument('Comment', {
        comment_type: 'Comment',
        reference_type: documentType,
        reference_id: target,
        comment_by: this.context.actor(),
        content
      })
      .pipe(finalize(() => this.submitting.set(false)))
      .subscribe({
        next: saved => {
          const commentId = String(saved['id'] ?? saved['name'] ?? Date.now());
          const pendingAttachments = this.pendingFiles().map((file, index) => ({
            id: `${commentId}-${index}-${file.size}`,
            label: file.name,
            href: '#'
          }));
          this.uploadPendingFiles(commentId, String(target), String(documentType));
          this.comments.update(current => [
            {
              id: commentId,
              content: String(saved['content'] ?? content),
              createdBy: this.context.actor(),
              createdAt: String(saved['created_at'] ?? new Date().toISOString()),
              attachments: pendingAttachments
            },
            ...current
          ]);
          this.newComment.set('');
          this.pendingFiles.set([]);
        }
      });
  }

  protected queueAttachments(event: Event): void {
    const input = event.target as HTMLInputElement;
    const files = Array.from(input.files ?? []);
    input.value = '';
    if (files.length === 0) {
      return;
    }

    this.pendingFiles.update(current => [...current, ...files]);
  }

  private loadComments(documentType: string, documentReference: string, documentName?: string | null): void {
    const requestKey = `${documentType}:${documentReference}`;
    this.commentsRequestKey.set(requestKey);
    this.loadingComments.set(true);
    this.http
      .getList('Comment', { reference_type: documentType, reference_id: documentReference })
      .pipe(finalize(() => this.loadingComments.set(false)))
      .subscribe({
        next: records => {
          if (this.commentsRequestKey() !== requestKey) {
            return;
          }
          const commentRecords = records.filter(record =>
            this.matchesReferenceRecord(record, documentType, documentReference, documentName)
          );
          if (commentRecords.length === 0) {
            this.comments.set([]);
            return;
          }

          forkJoin(
            commentRecords.map(record =>
              this.http.getList('File', {
                attached_to_type: 'Comment',
                attached_to_id: String(record['id'] ?? record['name'])
              })
            )
          ).subscribe({
            next: attachmentGroups => {
              if (this.commentsRequestKey() !== requestKey) {
                return;
              }
              this.comments.set(
                commentRecords.map((record, index) => ({
                  id: String(record['id'] ?? record['name']),
                  content: String(record['content'] ?? ''),
                  createdBy: String(record['comment_by'] ?? 'Unknown'),
                  createdAt: String(record['created_at'] ?? ''),
                  attachments: attachmentGroups[index].map(file => ({
                    id: String(file['name'] ?? ''),
                    label: String(file['original_file_name'] ?? file['file_name'] ?? file['name'] ?? 'Attachment'),
                    href: this.resolveAttachmentHref(file)
                  }))
                }))
              );
            },
            error: () => {
              this.comments.set(
                commentRecords.map(record => ({
                  id: String(record['id'] ?? record['name']),
                  content: String(record['content'] ?? ''),
                  createdBy: String(record['comment_by'] ?? 'Unknown'),
                  createdAt: String(record['created_at'] ?? ''),
                  attachments: []
                }))
              );
            }
          });
        }
      });
  }

  private loadVersions(documentType: string, documentReference: string, documentName?: string | null): void {
    const requestKey = `${documentType}:${documentReference}:${++this.activityRequest}`;
    this.versionsRequestKey.set(requestKey);
    this.hasMoreVersions.set(false);
    this.versions.set([]);
    this.loadingVersions.set(true);
    this.audit
      .versions(documentType, documentReference)
      .pipe(finalize(() => this.loadingVersions.set(false)))
      .subscribe({
        next: records => {
          if (this.versionsRequestKey() !== requestKey) {
            return;
          }
          this.changesError.set('');
          this.hasMoreVersions.set(records.length > 20);
          this.mergeVersions(records.filter(record => this.matchesReferenceRecord(record,documentType,documentReference,documentName)));
          this.resolveLinkNames();
        }, error: () => { if(this.versionsRequestKey() === requestKey) {this.versions.set([]);this.changesError.set('Field changes unavailable. Check access or refresh.');} }
      });
  }

  private mergeVersions(records: BaobabDocument[]): void {
    const incoming: VersionRecord[] = records.map(record => ({
      id: String(record['name'] ?? record['id']), changedBy: String(record['changed_by'] ?? 'Unknown'),
      createdAt: String(record['created_at'] ?? ''),
      changes: this.normalizeChanges(String(record['ref_type'] ?? this.documentType()),record['changes'])
    }));
    const merged = Array.from(new Map([...this.versions(),...incoming].map(row => [row.id,row])).values())
      .sort((a,b) => b.createdAt.localeCompare(a.createdAt) || b.id.localeCompare(a.id));
    if (merged.length > 20) this.hasMoreVersions.set(true);
    this.versions.set(merged.slice(0,20));
    this.changesError.set('');
  }

  private matchesReferenceRecord(
    record: Record<string, unknown>,
    documentType: string,
    documentReference: string,
    documentName?: string | null
  ): boolean {
    const documentTypeCandidates = [record['reference_type'], record['ref_type']]
      .map(value => String(value ?? '').trim())
      .filter(Boolean);
    const referenceCandidates = [
      record['reference_id'],
      record['ref_id'],
      record['reference_name'],
      record['document_name'],
      record['name']
    ]
      .map(value => String(value ?? '').trim())
      .filter(Boolean);
    const targetCandidates = [documentReference, documentName ?? '']
      .map(value => String(value).trim())
      .filter(Boolean);

    const documentTypeMatches = documentTypeCandidates.length === 0 || documentTypeCandidates.includes(documentType);
    const referenceMatches = referenceCandidates.length === 0 || targetCandidates.some(target => referenceCandidates.includes(target));
    return documentTypeMatches && referenceMatches;
  }

  /** A changed value as people know it: a linked record by its name rather than its id. */
  protected display(field: string, value: string): string {
    const target = this.linkTargets()[field];
    return (target && this.linkNames()[`${target}:${value}`]) || value;
  }

  private resolveLinkNames(): void {
    const targets = this.linkTargets();
    for (const version of this.versions()) {
      for (const change of version.changes) {
        const target = targets[change.field];
        for (const value of target ? [change.from, change.to] : []) {
          const key = `${target}:${value}`;
          if (!value || value === 'empty' || this.requestedLinks.has(key)) continue;
          this.requestedLinks.add(key);
          this.http.getDocument(target, value, true).subscribe({
            next: record => this.linkNames.update(names => ({ ...names, [key]: String(record['name'] ?? value) })),
            error: () => void 0
          });
        }
      }
    }
  }

  protected fieldLabel(field: string): string {
    const label = this.fieldLabels()[field];
    if (label) {
      return label;
    }
    const words = field.replace(/[_-]+/g, ' ').trim();
    return words.charAt(0).toUpperCase() + words.slice(1);
  }

  protected codeDiffPrefix(line: CodeDiffLine): string {
    return line.type === 'added' ? '+' : line.type === 'removed' ? '-' : ' ';
  }

  private normalizeChanges(documentType: string, value: unknown): VersionRecord['changes'] {
    return normalizeVersionChangesPayload(value).map(change => ({
      field: change.field,
      from: formatVersionChangeValue(change.oldValue),
      to: formatVersionChangeValue(change.newValue),
      codeDiff: documentType === CLIENT_SCRIPT_DOCUMENT_TYPE && change.field === CLIENT_SCRIPT_SCRIPT_FIELD
        ? buildCodeDiff(change.oldValue, change.newValue)
        : undefined
    }));
  }

  private resolveAttachmentHref(file: Record<string, unknown>): string {
    const directUrl = [file['downloadUrl'], file['url'], file['file_url']]
      .find(value => typeof value === 'string' && value.trim().length > 0);
    if (typeof directUrl === 'string' && directUrl.trim()) {
      return directUrl;
    }

    return buildFileContentPath(String(file['name'] ?? ''));
  }

  private uploadPendingFiles(commentId: string, target: string, documentType: string): void {
    const files = this.pendingFiles();
    if (files.length === 0) {
      return;
    }

    forkJoin(
      files.map(file =>
        this.http.uploadFile(file, {
          documentType: 'Comment',
          documentId: commentId,
          folderPath: `/comments/${documentType}/${target}`,
          isPrivate: true
        })
      )
    ).subscribe({
      next: () =>
        this.overlay.showSuccess(
          'Comment Attachments Uploaded',
          `${files.length} attachment${files.length === 1 ? '' : 's'} saved.`
        ),
      error: () =>
        this.overlay.showError(
          'Attachment Upload Failed',
          'The comment was saved, but one or more attachments failed to upload.'
        )
    });
  }
}
