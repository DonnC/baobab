import { formatDate } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, combineLatest, forkJoin, map, of, switchMap } from 'rxjs';
import { DocumentDefinition, VfRendererButtonEvent, VfRendererChangeEvent } from 'vant-flow';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { EmptyStateComponent } from '../../shared/ui/empty-state/empty-state.component';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import {
  LucideAngularModule,
  LUCIDE_ICONS,
  LucideIconProvider,
  Save,
  MoreVertical,
  Code,
  FolderOpen,
  PanelRightClose,
  PanelRightOpen
} from 'lucide-angular';

const icons = { Save, MoreVertical, Code, FolderOpen, PanelRightClose, PanelRightOpen };

function createAttachmentDraftId(): string {
  const runtimeCrypto = globalThis.crypto as Crypto | undefined;
  if (typeof runtimeCrypto?.randomUUID === 'function') {
    return runtimeCrypto.randomUUID();
  }

  const timestamp = Date.now().toString(16);
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, token => {
    const random = Math.floor(Math.random() * 16);
    const value = token === 'x' ? random : (random & 0x3) | 0x8;
    return value.toString(16);
  }).replace(/^.{8}/, timestamp.padStart(8, '0').slice(-8));
}

import {
  BaobabDocTypeAuthoringRequest,
  BaobabExtractedSchemaContract,
  BaobabDocument
} from '../../data-access/models/baobab-api.models';
import {
  APP_ROUTE,
  DESK_ROUTE,
  DEV_MODE_QUERY_PARAM,
  DEV_MODE_VALUE,
  NEW_DOCUMENT_KEY
} from '../../utils/constants/routes.const';
import { extractBaobabContract } from '../../utils/helpers/schema-flattener';
import { mergeRuntimeMetadataWithDocumentChoices } from '../../utils/helpers/document-runtime-metadata.helper';
import { BAOBAB_ATTACHMENT_DRAFT_ID_FIELD } from '../../utils/constants/baobab-media.const';
import { DOCSTATUS_SUBMITTED } from '../../utils/constants/docstatus.const';
import { ActivityPanelComponent } from './activity-panel/activity-panel.component';
import { BaobabLinkDataSourceService } from './baobab-link-data-source.service';
import { BaobabMediaService } from './baobab-media.service';
import { BaobabScriptBridgeService } from './baobab-script-bridge.service';
import { ClientScriptStudioComponent } from './client-script-studio.component';
import { DocumentDraftStateService } from './document-draft-state.service';
import { DocumentViewFacade } from './document-view.facade';
import { VantWrapperComponent } from './vant-wrapper/vant-wrapper.component';
import { ShellStateService } from '../shell/shell-state.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';
import { updateSchemaDocumentMetadata } from '../../utils/helpers/vant-schema-runtime.helper';
import { WebPageStudioComponent } from './web-page-studio.component';
import {
  buildCodeDiff,
  CodeDiffLine,
  formatVersionChangeValue,
  normalizeVersionChangesPayload
} from '../../utils/helpers/version-changes.helper';
import { SYSTEM_DATE_TIME_FORMAT } from '../../utils/constants/ui-shell.const';
import { buildDocumentRecordFingerprint, normalizeDocumentRecordForForm } from '../../utils/helpers/document-record.helper';
import { CLIENT_SCRIPT_DOCTYPE, CLIENT_SCRIPT_SCRIPT_FIELD } from '../../utils/constants/document-fields.const';

@Component({
  selector: 'app-document-view',
  host: { class: 'flex min-h-0 flex-1 overflow-hidden' },
  imports: [
    FormsModule,
    RouterLink,
    IconComponent,
    StatusBadgeComponent,
    VantWrapperComponent,
    ClientScriptStudioComponent,
    WebPageStudioComponent,
    ActivityPanelComponent,
    EmptyStateComponent,
    LucideAngularModule
  ],
  providers: [{
    provide: LUCIDE_ICONS,
    multi: true,
    useValue: new LucideIconProvider(icons)
  }],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './document-view.component.html'
})
export class DocumentViewComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly facade = inject(DocumentViewFacade);
  private readonly http = inject(BaobabHttpService);
  private readonly overlay = inject(OverlayManagerService);
  private readonly scriptBridge = inject(BaobabScriptBridgeService);
  private readonly shellState = inject(ShellStateService);
  private readonly schemaCache = inject(SchemaCacheService);
  private readonly mediaService = inject(BaobabMediaService);
  private readonly linkDataSourceService = inject(BaobabLinkDataSourceService);
  private readonly documentDraftState = inject(DocumentDraftStateService);

  private readonly routeState$ = combineLatest([
    this.route.paramMap,
    this.route.queryParamMap
  ]).pipe(
    map(([params, query]) => ({
      doctype: params.get('doctype') ?? 'Task',
      name: params.get('name'),
      mode: query.get(DEV_MODE_QUERY_PARAM)
    }))
  );

  protected readonly vm = toSignal(
    this.routeState$.pipe(
      switchMap(({ doctype, name, mode }) => this.facade.load(doctype, name, mode))
    ),
    { initialValue: null }
  );
  protected readonly clientScriptTarget = toSignal(
    this.route.queryParamMap.pipe(map(query => query.get('target'))),
    { initialValue: null }
  );
  protected readonly documentChoices = toSignal(
    combineLatest([this.shellState.status$, this.routeState$]).pipe(
      switchMap(([status, routeState]) => {
        const needsDocumentChoices = routeState.mode === DEV_MODE_VALUE || routeState.doctype === CLIENT_SCRIPT_DOCTYPE;
        if (!needsDocumentChoices || status.loaded_doctypes.length === 0) {
          return of([]);
        }

        return forkJoin(
          status.loaded_doctypes.map(doctype =>
            combineLatest({
              schema: this.schemaCache.getSchema(doctype).pipe(catchError(() => of(null))),
              authoring: this.schemaCache.getAuthoring(doctype).pipe(catchError(() => of(null)))
            })
          )
        ).pipe(
          map(records =>
            records
              .filter(
                (record): record is { schema: NonNullable<(typeof records)[number]['schema']>; authoring: (typeof records)[number]['authoring'] } =>
                  record.schema !== null
              )
              .map(
                ({ schema, authoring }) =>
                  ({
                    doctype: schema.resource_name,
                    label: schema.resource_label,
                    module: schema.module,
                    description: schema.resource_label,
                    icon: 'folder',
                    accent: 'slate',
                    isSystem: false,
                    isChild: authoring?.extracted_schema?.is_child_doctype ?? false
                  }) satisfies WorkspaceDocumentSummary
              )
          )
        );
      })
    ),
    { initialValue: [] }
  );

  protected readonly contractOpen = signal(false);
  protected readonly documentSettingsOpen = signal(false);
  protected readonly activityCollapsed = signal(true);
  protected readonly versionFormFallback = signal(false);
  protected readonly optionsMenuOpen = signal(false);
  protected readonly draftSchema = signal<DocumentDefinition | null>(null);
  protected readonly attachmentDraftId = signal<string | null>(null);
  private readonly attachmentContextKey = signal<string | null>(null);
  protected readonly saving = signal(false);
  private readonly newRecordContextKey = signal<string | null>(null);
  private readonly initialDraftRecord = signal<Record<string, unknown> | null>(null);

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly newDocumentKey = NEW_DOCUMENT_KEY;
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };
  protected readonly activeSchema = computed(() => this.draftSchema() ?? this.vm()?.schemaDocument ?? null);
  protected readonly formInitialData = computed(() => this.initialDraftRecord() ?? this.vm()?.record ?? null);
  protected readonly normalizedFormInitialData = computed(() =>
    normalizeDocumentRecordForForm(this.formInitialData() as Record<string, unknown> | null)
  );
  protected readonly isClientScriptDesk = computed(() => this.vm()?.doctype === 'ClientScript' && !this.vm()?.builderMode);
  protected readonly isWebPageDesk = computed(() => this.vm()?.doctype === 'WebPage' && !this.vm()?.builderMode);
  protected readonly readonly = computed(() => {
    const current = this.vm();
    if (!current?.builderMode && Number(current?.record?.['docstatus'] ?? 0) === DOCSTATUS_SUBMITTED) {
      return true;
    }

    if (current?.builderMode || !current?.documentName) {
      return false;
    }

    const schema = this.activeSchema() as Record<string, unknown> | null;
    const metadata = (schema?.['metadata'] ?? null) as Record<string, unknown> | null;
    return Boolean(schema?.['readonly_after_save'] ?? metadata?.['readonly_after_save']);
  });
  protected readonly activeContract = computed<BaobabExtractedSchemaContract | null>(() => {
    const schema = this.activeSchema();
    return schema ? extractBaobabContract(schema) : null;
  });
  protected readonly builderMetadata = computed(() =>
    mergeRuntimeMetadataWithDocumentChoices(this.vm()?.metadata ?? null, this.documentChoices())
  );
  protected readonly mediaHandler = computed(() => {
    const current = this.vm();
    if (!current || current.builderMode || this.readonly()) {
      return null;
    }
    return this.mediaService.createMediaHandler({
      documentType: current.doctype,
      documentId: current.record?.['id'] ? String(current.record['id']) : null,
      attachmentDraftId: current.record?.['id'] ? null : this.attachmentDraftId()
    });
  });
  protected readonly mediaResolver = computed(() => this.mediaService.createMediaResolver());
  protected readonly authoringAutoname = computed(() => {
    const schema = this.activeSchema() as Record<string, unknown> | null;
    return typeof schema?.['autoname'] === 'string' ? schema['autoname'] : '';
  });
  protected readonly authoringTrackChanges = computed(() => {
    const schema = this.activeSchema() as Record<string, unknown> | null;
    return Boolean(schema?.['track_changes']);
  });
  protected readonly authoringReadonlyAfterSave = computed(() => {
    const schema = this.activeSchema() as Record<string, unknown> | null;
    const metadata = (schema?.['metadata'] ?? null) as Record<string, unknown> | null;
    return Boolean(schema?.['readonly_after_save'] ?? metadata?.['readonly_after_save']);
  });
  protected readonly authoringUserCannotCreate = computed(() => {
    const schema = this.activeSchema() as Record<string, unknown> | null;
    const metadata = (schema?.['metadata'] ?? null) as Record<string, unknown> | null;
    return Boolean(schema?.['user_cannot_create'] ?? metadata?.['user_cannot_create']);
  });
  protected readonly authoringIsChildDoctype = computed(() => {
    const schema = this.activeSchema() as Record<string, unknown> | null;
    const metadata = (schema?.['metadata'] ?? null) as Record<string, unknown> | null;
    return Boolean(schema?.['is_child_doctype'] ?? metadata?.['is_child_doctype']);
  });
  protected readonly linkDataSource = this.linkDataSourceService.dataSource;
  protected readonly linkRequestObserver = () => void 0;
  protected readonly isVersionDocument = computed(() => this.vm()?.doctype === 'Version' && !this.vm()?.builderMode);
  protected readonly showActivityPanel = computed(() => {
    const current = this.vm();
    return Boolean(current && !current.builderMode && current.documentName && current.doctype !== 'Version');
  });
  protected readonly versionChanges = computed(() => this.normalizeVersionChanges(this.versionChangesPayload()));
  private readonly savedFormFingerprint = signal('');
  private readonly currentFormFingerprint = signal('');
  protected readonly isNewRecord = computed(() => !this.vm()?.documentName);
  protected readonly hasUnsavedChanges = computed(() => {
    const current = this.vm();
    if (!current || current.builderMode) {
      return false;
    }

    if (!current.documentName) {
      return true;
    }

    return this.currentFormFingerprint() !== this.savedFormFingerprint();
  });
  protected readonly recordStateLabel = computed(() => {
    if (this.isNewRecord()) {
      return 'New';
    }

    return this.hasUnsavedChanges() ? 'Unsaved' : null;
  });
  protected readonly webPageOpenPath = computed(() => {
    if (!this.isWebPageDesk()) {
      return null;
    }
    const routePath = this.vm()?.record?.['route_path'];
    if (typeof routePath !== 'string' || !routePath.trim()) {
      return null;
    }
    return routePath.startsWith('/') ? routePath : `/${routePath}`;
  });
  protected readonly canCreateNewRecord = computed(() => {
    const current = this.vm();
    if (!current) {
      return false;
    }
    return !Boolean(current.extractedContract.user_cannot_create);
  });

  constructor() {
    effect(() => {
      const current = this.vm();
      if (!current) {
        return;
      }

      this.draftSchema.set(current.schemaDocument);
      const contextKey = `${current.doctype}:${current.documentName ?? 'new'}`;
      if (this.attachmentContextKey() !== contextKey) {
        this.attachmentContextKey.set(contextKey);
        this.attachmentDraftId.set(null);
      }
      if (current.record?.['id']) {
        this.attachmentDraftId.set(null);
      } else if (!this.attachmentDraftId()) {
        this.attachmentDraftId.set(createAttachmentDraftId());
      }
      const draftContextKey = `${current.doctype}:${current.documentName ?? NEW_DOCUMENT_KEY}`;
      if (this.newRecordContextKey() !== draftContextKey) {
        this.newRecordContextKey.set(draftContextKey);
        if (!current.documentName) {
          this.initialDraftRecord.set(this.documentDraftState.consumeDraft(current.doctype));
        } else {
          this.initialDraftRecord.set(null);
        }
      }
      const fingerprint = buildDocumentRecordFingerprint(
        normalizeDocumentRecordForForm(this.formInitialData() as Record<string, unknown> | null)
      );
      this.savedFormFingerprint.set(fingerprint);
      this.currentFormFingerprint.set(fingerprint);
      this.scriptBridge.mount(current.doctype, current.documentName, this.builderMetadata());
    });
  }

  protected toggleActivityCollapsed(): void {
    this.activityCollapsed.update(current => !current);
  }

  protected toggleDocumentSettings(): void {
    this.documentSettingsOpen.update(current => !current);
  }

  protected toggleOptionsMenu(): void {
    this.optionsMenuOpen.update(current => !current);
  }

  protected copyRecordLink(): void {
    this.optionsMenuOpen.set(false);
    void navigator.clipboard?.writeText(globalThis.location.href);
    this.overlay.showSuccess('Link Copied', 'The record link was copied to your clipboard.');
  }

  protected openWebPage(): void {
    const path = this.webPageOpenPath();
    if (!path) {
      return;
    }
    void this.router.navigateByUrl(path);
  }

  protected createNewRecord(): void {
    const current = this.vm();
    if (!current) {
      return;
    }
    this.optionsMenuOpen.set(false);
    this.documentDraftState.clearDraft(current.doctype);
    this.router.navigate(['/', this.deskRoute, this.appRoute, current.doctype, 'new']);
  }

  protected copyCurrentRecord(): void {
    const current = this.vm();
    if (!current?.record) {
      return;
    }

    const copyPayload = this.sanitizedCopyPayload(current.record);
    this.optionsMenuOpen.set(false);
    this.documentDraftState.setCopyDraft(current.doctype, copyPayload);
    this.router.navigate(['/', this.deskRoute, this.appRoute, current.doctype, 'new']);
  }

  protected deleteCurrentRecord(): void {
    const current = this.vm();
    const documentName = current?.documentName;
    if (!current || !documentName) {
      return;
    }

    this.optionsMenuOpen.set(false);
    this.overlay.confirm(`Delete ${current.resourceLabel} "${documentName}"?`).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }

      this.http.deleteDocument(current.doctype, documentName).subscribe({
        next: () => {
          this.refreshWorkspaceForSecuritySensitiveChange(current.doctype);
          this.overlay.showSuccess('Record Deleted', `${current.resourceLabel} was deleted.`);
          this.router.navigate(this.listRouteLink());
        }
      });
    });
  }

  protected onSchemaChange(document: DocumentDefinition): void {
    this.draftSchema.set(document);
  }

  protected updateAutoname(value: string): void {
    const schema = this.activeSchema();
    if (!schema) {
      return;
    }
    this.draftSchema.set(updateSchemaDocumentMetadata(schema, { autoname: value || null }));
  }

  protected updateTrackChanges(value: boolean): void {
    const schema = this.activeSchema();
    if (!schema) {
      return;
    }
    this.draftSchema.set(updateSchemaDocumentMetadata(schema, { track_changes: value }));
  }

  protected updateReadonlyAfterSave(value: boolean): void {
    const schema = this.activeSchema();
    if (!schema) {
      return;
    }
    this.draftSchema.set(updateSchemaDocumentMetadata(schema, { readonly_after_save: value }));
  }

  protected updateUserCannotCreate(value: boolean): void {
    const schema = this.activeSchema();
    if (!schema) {
      return;
    }
    this.draftSchema.set(updateSchemaDocumentMetadata(schema, { user_cannot_create: value }));
  }

  protected updateChildDoctype(value: boolean): void {
    const schema = this.activeSchema();
    if (!schema) {
      return;
    }

    if (!value && this.authoringIsChildDoctype()) {
      return;
    }

    this.draftSchema.set(updateSchemaDocumentMetadata(schema, { is_child_doctype: value }));
  }

  protected onFormAction(event: VfRendererButtonEvent): void {
    const current = this.vm();
    if (!current || this.readonly()) {
      return;
    }
    const payload = {
      ...event.rawData,
      ...(current.record?.['id']
        ? {}
        : { [BAOBAB_ATTACHMENT_DRAFT_ID_FIELD]: this.attachmentDraftId() })
    };

    this.saving.set(true);
    this.facade.saveDocument(current.doctype, current.documentName, payload).subscribe({
      next: saved => {
        this.saving.set(false);
        this.attachmentDraftId.set(null);
        this.facade.primeDocument(current.doctype, saved);
        this.refreshWorkspaceForSecuritySensitiveChange(current.doctype);
        const fingerprint = buildDocumentRecordFingerprint(saved);
        this.savedFormFingerprint.set(fingerprint);
        this.currentFormFingerprint.set(fingerprint);
        this.overlay.showSuccess('Document Saved', `${current.resourceLabel} was saved successfully.`);

        if (!current.documentName && typeof saved['name'] === 'string') {
          this.router.navigate(['/', this.deskRoute, this.appRoute, current.doctype, saved['name']]);
        }
      },
      error: () => this.saving.set(false)
    });
  }

  protected onFormChange(event: VfRendererChangeEvent): void {
    this.currentFormFingerprint.set(
      buildDocumentRecordFingerprint(event.data as Record<string, unknown>)
    );
  }

  protected saveAuthoring(): void {
    const current = this.vm();
    const schema = this.activeSchema();
    const contract = this.activeContract();
    if (!current || !schema || !contract) {
      return;
    }

    const request: BaobabDocTypeAuthoringRequest = {
      vant_schema: schema,
      extracted_schema: contract,
      client_script: null
    };

    this.saving.set(true);
    this.facade.saveAuthoring(current.doctype, request).subscribe({
      next: () => {
        this.facade.invalidate(current.doctype);
        this.saving.set(false);
        this.refreshWorkspaceForSecuritySensitiveChange(current.doctype);
        this.overlay.showSuccess('Authoring Saved', 'Baobab refreshed the runtime schema.');
      },
      error: () => this.saving.set(false)
    });
  }

  ngOnDestroy(): void {
    this.scriptBridge.unmount();
  }

  protected documentStatusLabel(): string {
    const current = this.vm();
    if (!current) {
      return 'Draft';
    }

    if (current.builderMode) {
      return 'Dev Mode';
    }

    const value = current.record?.['status'] ?? current.record?.['docstatus'];
    if (Number(current.record?.['docstatus'] ?? 0) === DOCSTATUS_SUBMITTED) {
      return 'Submitted';
    }
    return value ? String(value) : 'Draft';
  }

  protected documentStatusTone(): 'success' | 'warning' | 'neutral' | 'danger' {
    return /done|complete|approved|active/i.test(this.documentStatusLabel())
      ? 'success'
      : /pending|draft|review|dev/i.test(this.documentStatusLabel())
        ? 'warning'
        : /fail|failed|error|reject|rejected|cancel|false|no/i.test(this.documentStatusLabel())
          ? 'danger'
          : 'neutral';
  }

  protected moduleLabel(): string {
    return this.vm()?.extractedContract.module.replace(/[-_]/g, ' ').toUpperCase() ?? 'WORKSPACE';
  }

  protected moduleRouteLink(): string[] {
    return ['/', this.deskRoute, 'module', this.vm()?.extractedContract.module ?? 'core'];
  }

  private refreshWorkspaceForSecuritySensitiveChange(doctype: string): void {
    if (['RolePermission', 'Role', 'User', 'WebPage', 'InstalledApp'].includes(doctype)) {
      this.shellState.refreshWorkspace();
    }
  }

  protected listRouteLink(): string[] {
    return ['/', this.deskRoute, this.appRoute, this.vm()?.doctype ?? 'Task'];
  }

  protected toggleVersionFallback(): void {
    this.versionFormFallback.update(current => !current);
  }

  protected versionMetaValue(key: string): string {
    const record = this.vm()?.record;
    return record?.[key] === null || record?.[key] === undefined ? 'Not set' : String(record[key]);
  }

  protected versionAuthor(): string {
    const record = this.vm()?.record;
    const author = record?.['changed_by'] ?? record?.['modified_by'] ?? record?.['created_by'];
    return author === null || author === undefined || author === '' ? 'Unknown' : String(author);
  }

  protected versionTimestamp(): string {
    const record = this.vm()?.record;
    const value = record?.['created_at'] ?? record?.['createdAt'] ?? record?.['created_on'] ?? record?.['creation'] ?? record?.['modified_at'] ?? record?.['updated_at'];
    if (typeof value !== 'string' || Number.isNaN(Date.parse(value))) {
      return value === null || value === undefined || value === '' ? 'Not set' : String(value);
    }

    return formatDate(value, SYSTEM_DATE_TIME_FORMAT, 'en-GB');
  }

  protected versionDocumentLink(): string[] | null {
    const doctype = this.versionMetaValueRaw('ref_doctype');
    const name = this.versionMetaValueRaw('ref_id');
    if (!doctype || !name) {
      return null;
    }
    return ['/', this.deskRoute, this.appRoute, doctype, name];
  }

  protected currentDocumentId(): string | null {
    const value = this.vm()?.record?.['id'];
    return value === null || value === undefined || value === '' ? null : String(value);
  }

  private sanitizedCopyPayload(record: BaobabDocument): Record<string, unknown> {
    const excludedKeys = new Set([
      'id',
      'name',
      'docstatus',
      'created_at',
      'created_by',
      'modified_at',
      'modified_by',
      'creation',
      'owner'
    ]);

    return Object.fromEntries(
      Object.entries(record).filter(([key, value]) => {
        if (excludedKeys.has(key)) {
          return false;
        }
        if (value === undefined) {
          return false;
        }
        return true;
      })
    );
  }

  private versionChangesPayload(): unknown {
    const record = this.vm()?.record;
    return record?.['changes'] ?? record?.['Changes'] ?? record?.['CHANGES'];
  }

  protected splitDiff(value: unknown): string[] {
    const text = this.formatDiffValue(value);
    return text.split(/\r?\n/);
  }

  protected isClientScriptCodeChange(change: { field: string }): boolean {
    return this.versionMetaValueRaw('ref_doctype') === CLIENT_SCRIPT_DOCTYPE
      && change.field === CLIENT_SCRIPT_SCRIPT_FIELD;
  }

  protected codeDiffLines(change: { oldValue: unknown; newValue: unknown }): CodeDiffLine[] {
    return buildCodeDiff(change.oldValue, change.newValue);
  }

  protected codeDiffPrefix(line: CodeDiffLine): string {
    return line.type === 'added' ? '+' : line.type === 'removed' ? '-' : ' ';
  }

  private normalizeVersionChanges(value: unknown): Array<{ field: string; oldValue: unknown; newValue: unknown }> {
    return normalizeVersionChangesPayload(value).map(change => ({
      field: change.field,
      oldValue: change.oldValue,
      newValue: change.newValue
    }));
  }

  private versionMetaValueRaw(key: string): string | null {
    const record = this.vm()?.record;
    const value = record?.[key];
    return value === null || value === undefined || value === '' ? null : String(value);
  }

  private formatDiffValue(value: unknown): string {
    return formatVersionChangeValue(value);
  }
}
