import { Tab, TabContent, TabList, TabPanel, Tabs } from '@angular/aria/tabs';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { RealtimeService, VERSION_RECORDED_CATEGORY } from '../../../core/realtime/realtime.service';
import { APP_ROUTE, DESK_ROUTE, TIMELINE_ROUTE } from '../../../utils/constants/routes.const';
import { encodeFilters } from '../../../utils/helpers/list-filter.helper';
import { finalize, forkJoin } from 'rxjs';
import { BbDatetime, BbIcon, BbOverlay, initials } from '@baobab/ui-angular';

import { RequestContextService } from '../../../core/auth/request-context.service';
import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { buildFileContentPath } from '../../../utils/constants/api-endpoints.const';
import { CLIENT_SCRIPT_DOCUMENT_TYPE, CLIENT_SCRIPT_SCRIPT_FIELD } from '../../../utils/constants/document-fields.const';
import {
  buildCodeDiff,
  CodeDiffLine,
  formatVersionChangeValue,
  normalizeVersionChangesPayload
} from '../../../utils/helpers/version-changes.helper';
import { ActivityItem } from '../document-view.facade';
import { AutomationService } from '../../automation/automation.service';
import { AuditService } from '../../audit/audit.service';
import { BaobabDocument } from '../../../data-access/models/baobab-api.models';
import { MentionInputComponent } from '../../mentions/mention-input.component';
import { SeenByComponent } from './seen-by.component';
import { MentionTextComponent } from '../../mentions/mention-text.component';
import { DocumentAutomationComponent } from '../../automation/document-automation.component';
import { ResizablePanelDirective } from '../../../shared/ui/resizable/resizable-panel.directive';
import { FeedEntryComponent } from '../../../shared/ui/feed-entry/feed-entry.component';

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

/** A date and time as the server writes it: 2026-12-30T15:57:21.064227Z. */
const ISO_MOMENT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d+)?)?(Z|[+-]\d{2}:?\d{2})$/;

type ActivityChange = VersionRecord['changes'][number];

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
  imports: [SeenByComponent, ResizablePanelDirective, FeedEntryComponent, Tab, TabContent, TabList, TabPanel, Tabs, RouterLink, BbIcon, DocumentAutomationComponent, MentionInputComponent, MentionTextComponent],
  templateUrl: './activity-panel.component.html'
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
  private readonly overlay = inject(BbOverlay);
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
  /** The record's type tracks views, so the Activity tab says how many people saw it this week. */
  readonly trackViews = input(false);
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

  /** A changed value as people know it: a linked record by its name, a moment in local time, rich text as its words. */
  protected display(field: string, value: string): string {
    const target = this.linkTargets()[field];
    const linked = target && this.linkNames()[`${target}:${value}`];
    if (linked) return linked;
    if (value === 'true' || value === 'false') return value === 'true' ? 'Yes' : 'No';
    if (ISO_MOMENT.test(value)) {
      const moment = new Date(value);
      if (!Number.isNaN(moment.getTime())) return moment.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' });
    }
    if (/<[a-z][^>]*>/i.test(value)) {
      const text = new DOMParser().parseFromString(value, 'text/html').body.textContent?.trim() ?? '';
      return text.length > 160 ? `${text.slice(0, 160)}…` : text;
    }
    return value;
  }

  protected isEmpty(value: string | null | undefined): boolean {
    return value === null || value === undefined || value === '' || value === 'empty';
  }

  /** The changes shown as rows of one card; code changes get their own diff below it. */
  protected plainChanges(changes: ActivityChange[] | undefined): ActivityChange[] {
    return (changes ?? []).filter(change => !change.codeDiff?.length);
  }

  protected codeChanges(changes: ActivityChange[] | undefined): ActivityChange[] {
    return (changes ?? []).filter(change => change.codeDiff?.length);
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
