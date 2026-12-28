import { ChangeDetectionStrategy, Component, computed, effect, inject, linkedSignal, signal, untracked, viewChild } from '@angular/core';
import { form, FormField, FormRoot } from '@angular/forms/signals';
import { mismatch, newPassword } from '../../core/auth/new-password';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { BehaviorSubject, catchError, combineLatest, firstValueFrom, forkJoin, map, of, switchMap } from 'rxjs';
import { DocumentDefinition, VfFormContext, VfRendererButtonEvent, VfRendererChangeEvent, copyRecord, copyableValues } from 'vant-flow';
import { BbBrokenPart, BbDatetime, BbEmptyState, BbIcon, BbMenu, BbOverlay, BbStatusBadge, MenuChoice } from '@baobab/ui-angular';
import { BaobabDocumentAction, BaobabHttpService } from '../../data-access/api/baobab-http.service';
import {
  RECORD_CONFLICT_MESSAGE,
  RECORD_CONFLICT_TITLE,
  isRecordConflict
} from '../../core/errors/record-conflict';
import { LoadFailure, loadFailure } from '../../core/errors/load-failure';
import { renameNamingFields } from '../../utils/helpers/naming-rule.helper';
import { NamingRuleComponent } from '../../shared/ui/naming-rule/naming-rule.component';
import { randomId } from '../../utils/helpers/random-id';

import {
  BaobabDocumentAuthoringRequest,
  BaobabExtractedSchemaContract,
  BaobabDocument,
  BaobabSecuritySummary,
  BaobabTreeSettings
} from '../../data-access/models/baobab-api.models';
import {
  APP_ROUTE,
  CORE_DOCUMENTS_ROUTE,
  DEFAULT_DOCUMENT_VIEW_DATA_KEY,
  DESK_ROUTE,
  DEV_MODE_QUERY_PARAM,
  DEV_MODE_VALUE,
  NEW_DOCUMENT_KEY
} from '../../utils/constants/routes.const';
import { extractBaobabContract } from '../../utils/helpers/schema-flattener';
import { mergeRuntimeMetadataWithDocumentChoices } from '../../utils/helpers/document-runtime-metadata.helper';
import { BAOBAB_ATTACHMENT_DRAFT_ID_FIELD } from '../../utils/constants/baobab-media.const';
import { DOCSTATUS_CANCELLED, DOCSTATUS_SUBMITTED } from '../../utils/constants/docstatus.const';
import { registerUserApiFormButtons } from '../users/user-api-form-buttons';
import { actOnWorkflow, registerWorkflowButtons, shareWorkflowStatus } from '../workflow/workflow-form';
import { WorkflowAction, WorkflowService, WorkflowStatus } from '../workflow/workflow.service';
import { promptNotify } from '../notifications/notification-form-options';
import { AssistantRecordPanelComponent } from '../assistant/assistant-record-panel.component';
import { AI_SETTINGS_DOCUMENT_TYPE, AssistantService } from '../assistant/assistant.service';
import { RecordShareComponent } from '../sharing/record-share.component';
import { RecordPrintComponent } from '../print/record-print.component';
import { UserApiCredentialsComponent } from '../users/user-api-credentials.component';
import { ActivityPanelComponent } from './activity-panel/activity-panel.component';
import { BaobabLinkDataSourceService } from './baobab-link-data-source.service';
import { LinkedFieldsService } from './linked-fields.service';
import { BaobabMediaService } from './baobab-media.service';
import { ListPlaces } from '../../core/navigation/list-places.service';
import { BaobabScriptBridgeService } from './baobab-script-bridge.service';
import { ClientScriptStudioComponent } from './client-script-studio.component';
import { DocumentDraftStateService } from './document-draft-state.service';
import { DocumentViewFacade } from './document-view.facade';
import { SchemaNoticeComponent } from './schema-notice.component';
import { RecordTitlePipe } from '../../shared/pipes/record-title.pipe';
import { VantWrapperComponent } from './vant-wrapper/vant-wrapper.component';
import { ShellStateService } from '../shell/shell-state.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';
import { TreeSettingsComponent } from './tree-settings.component';
import { updateSchemaDocumentMetadata } from '../../utils/helpers/vant-schema-runtime.helper';
import { WebPageStudioComponent } from './web-page-studio.component';
import {
  buildCodeDiff,
  CodeDiffLine,
  formatVersionChangeValue,
  normalizeVersionChangesPayload
} from '../../utils/helpers/version-changes.helper';
import { buildDocumentRecordFingerprint, normalizeDocumentRecordForForm } from '../../utils/helpers/document-record.helper';
import { CLIENT_SCRIPT_DOCUMENT_TYPE, CLIENT_SCRIPT_SCRIPT_FIELD } from '../../utils/constants/document-fields.const';
import { BaobabSecretsService } from './baobab-secrets.service';
import { BRANDING_DOCUMENT_TYPE, BrandingService } from '../../core/branding/branding.service';
import { WorkflowApprovalPanelComponent } from '../workflow/workflow-approval-panel.component';

@Component({
  selector: 'app-document-view',
  host: { class: 'flex min-h-0 flex-1 overflow-hidden', '(window:beforeunload)': 'beforeUnload($event)' },
  imports: [WorkflowApprovalPanelComponent, TreeSettingsComponent, RecordTitlePipe,
    BbBrokenPart,
    BbMenu,
    FormField,
    FormRoot,
    RouterLink,
    BbIcon,
    NamingRuleComponent,
    BbStatusBadge,
    VantWrapperComponent,
    SchemaNoticeComponent,
    ClientScriptStudioComponent,
    WebPageStudioComponent,
    ActivityPanelComponent,
    AssistantRecordPanelComponent,
    UserApiCredentialsComponent,
    RecordShareComponent,
    RecordPrintComponent,
    BbDatetime,
    BbEmptyState
  ],
  providers: [LinkedFieldsService],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './document-view.component.html'
})
export class DocumentViewComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly facade = inject(DocumentViewFacade);
  private readonly http = inject(BaobabHttpService);
  private readonly overlay = inject(BbOverlay);
  private readonly secretsService = inject(BaobabSecretsService);
  private readonly branding = inject(BrandingService);
  private readonly scriptBridge = inject(BaobabScriptBridgeService);
  private readonly listPlaces = inject(ListPlaces);
  private readonly shellState = inject(ShellStateService);
  private readonly schemaCache = inject(SchemaCacheService);
  private readonly mediaService = inject(BaobabMediaService);
  private readonly linkDataSourceService = inject(BaobabLinkDataSourceService);
  private readonly linkedFields = inject(LinkedFieldsService);
  private readonly documentDraftState = inject(DocumentDraftStateService);

  private readonly routeState$ = combineLatest([
    this.route.paramMap,
    this.route.queryParamMap
  ]).pipe(
    map(([params, query]) => ({
      documentType: params.get('documentType') ?? 'Task',
      name: params.get('name'),
      mode: query.get(DEV_MODE_QUERY_PARAM)
    }))
  );

  /** The version the form's data is based on; a save is refused when the stored record has moved past it. */
  private loadedVersion: unknown = null;

  /** Ticks when the record changed on the server (an action ran), so the view loads it again. */
  protected readonly reload$ = new BehaviorSubject<void>(undefined);

  /** Why the record could not be opened; null while it loads or once it shows. */
  protected readonly loadFailure = signal<LoadFailure | null>(null);
  protected readonly vm = toSignal(
    combineLatest([this.routeState$, this.reload$]).pipe(
      switchMap(([{ documentType, name, mode }]) => {
        this.loadFailure.set(null);
        return this.facade.load(documentType, name, mode).pipe(catchError((error: unknown) => {
          this.loadFailure.set(loadFailure(error));
          return of(null);
        }));
      })
    ),
    { initialValue: null }
  );

  /** The document's actions this user may run, offered without any client script. */
  protected readonly runnableActions = toSignal(
    this.routeState$.pipe(
      switchMap(({ documentType, name, mode }) => mode === 'dev' || !name || name === 'new'
        ? of([] as BaobabDocumentAction[])
        : this.http.getDocumentActions(documentType, true).pipe(catchError(() => of([] as BaobabDocumentAction[])))),
      map(actions => actions.filter(action => action.allowed))
    ),
    { initialValue: [] as BaobabDocumentAction[] }
  );

  /** Who may set a user's password: anyone who may edit users. */
  private readonly canEditUsers = toSignal(
    this.shellState.status$.pipe(map(status => !!status?.security?.documents?.['User']?.write)),
    { initialValue: false }
  );
  private readonly documentPermissions = toSignal(
    this.shellState.status$.pipe(map(status => status?.security?.documents ?? {})), { initialValue: {} as BaobabSecuritySummary['documents'] });
  private readonly canCreateType = computed(() => this.documentPermissions()[this.vm()?.documentType ?? '']?.create !== false);
  protected readonly passwordOpen = signal(false);
  protected readonly passwordVisible = signal(false);
  private readonly passwords = signal({ password: '', confirm: '' });
  protected readonly passwordForm = form(this.passwords, path => newPassword(path.password, path.confirm),
    { name: 'user-password', submission: { action: () => this.savePassword() } });
  protected readonly passwordMismatch = mismatch;

  protected canManageUserCredentials(): boolean {
    const current = this.vm();
    return current?.documentType === 'User' && !!current.documentName && !current.builderMode
      && !!current.record?.['email'] && this.canEditUsers() && !this.readonly();
  }

  protected canSetPassword(): boolean { return this.canManageUserCredentials(); }
  protected userCredentialsChanged(): void { this.reload$.next(); }
  private readonly userApiControls = viewChild(UserApiCredentialsComponent);
  private readonly nativeForm = signal<VfFormContext | null>(null, {equal: () => false});
  protected formReady(frm: VfFormContext): void { this.nativeForm.set(frm); }
  private readonly assistant = inject(AssistantService);
  private readonly workflows = inject(WorkflowService);
  private workflowButtons = new Set<string>();
  protected readonly workflowStatus = signal<WorkflowStatus | null>(null);
  /** Opens on its own when the record waits for this person; stays as they leave it after that. */
  protected readonly approvalOpen = linkedSignal<WorkflowStatus | null, boolean>({ source: this.workflowStatus, computation: (status, previous) => previous?.value || status?.my_part === 'approver' });
  /** The record chat panel beside the form, opened from the Assistant button next to Activity. */
  protected readonly assistantOpen = signal(false);
  /** `?assistant=<conversation>` opens the record chat on that conversation, as links from the Assistant page do. */
  protected readonly assistantConversation = toSignal(this.route.queryParamMap.pipe(map(params => params.get('assistant'))),
    { initialValue: null });
  protected readonly showAssistantButton = computed(() => {
    const current = this.vm();
    return !!current && !current.builderMode && this.assistant.available(this.assistant.status());
  });
  /** The chat open beside the form; a new record's chat moves onto the record when it is saved. */
  protected readonly assistantChat = signal<string | null>(null);
  /** The form's latest values, which a chat about a new record sees. */
  private formValues: Record<string, unknown> = {};
  protected readonly assistantDraft = (): Record<string, unknown> => this.formValues;

  /** Puts the assistant's suggested values into the form; the user reviews them and saves as usual. */
  protected applyAssistantValues(values: Record<string, unknown>): void {
    const frm = this.nativeForm();
    if (!frm || this.readonly()) return;
    frm.set_value(mergeSuggestedRows(values, field => frm.get_value(field)));
  }

  /** Status, buttons and intro for a record in a workflow; only asked for when its document has one. */
  /** Counts status loads, so an answer for a record left behind never sets this record's buttons. */
  private workflowLoad = 0;

  private async loadWorkflow(frm: VfFormContext, type: string, name: string): Promise<void> {
    const ticket = ++this.workflowLoad;
    const status = await firstValueFrom(this.workflows.status(type, name)).catch(() => null);
    const vm = this.vm();
    if (ticket !== this.workflowLoad || vm?.documentType !== type || vm?.documentName !== name) return;
    this.workflowStatus.set(status);
    this.workflowButtons = registerWorkflowButtons(frm, status, this.workflowButtons,
      action => this.runWorkflowAction(frm, type, name, action));
    shareWorkflowStatus(frm, status);
  }

  private async runWorkflowAction(frm: VfFormContext, type: string, name: string, action: WorkflowAction): Promise<void> {
    if (await actOnWorkflow(frm, this.workflows, this.overlay, type, name, action, this.workflowStatus()?.step ?? null, this.hasUnsavedChanges())) this.reload$.next();
  }

  private async runUserCredentialCommand(action: 'generate' | 'revoke'): Promise<void> {
    if (!this.canManageUserCredentials()) return;
    if (this.hasUnsavedChanges()) {
      this.overlay.showInfo('Save profile first', 'Save your pending profile changes before managing API credentials.');
      return;
    }
    await this.userApiControls()?.[action]();
  }

  protected togglePasswordForm(): void {
    const open = !this.passwordOpen();
    this.passwordForm().reset({ password: '', confirm: '' }); this.passwordVisible.set(false);
    this.passwordOpen.set(open);
  }

  private async savePassword(): Promise<void> {
    const email = String(this.vm()?.record?.['email'] ?? '');
    if (!email) return;
    try {
      await firstValueFrom(this.http.setUserPassword(email, this.passwords().password));
    } catch {
      return; // The request interceptor already said why.
    }
    this.passwordForm().reset({ password: '', confirm: '' });
    this.passwordOpen.set(false);
    this.overlay.showSuccess('Password set', `${email} can sign in with the new password.`);
  }
  protected readonly runningAction = signal<string | null>(null);
  protected readonly clientScriptTarget = toSignal(
    this.route.queryParamMap.pipe(map(query => query.get('target'))),
    { initialValue: null }
  );
  protected readonly documentChoices = toSignal(
    combineLatest([this.shellState.status$, this.routeState$]).pipe(
      switchMap(([status, routeState]) => {
        const needsDocumentChoices = routeState.mode === DEV_MODE_VALUE || routeState.documentType === CLIENT_SCRIPT_DOCUMENT_TYPE;
        if (!needsDocumentChoices || status.loaded_document_types.length === 0) {
          return of([]);
        }

        return forkJoin(
          status.loaded_document_types.map(documentType =>
            combineLatest({
              schema: this.schemaCache.getSchema(documentType).pipe(catchError(() => of(null))),
              authoring: this.schemaCache.getAuthoring(documentType).pipe(catchError(() => of(null)))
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
                    documentType: schema.resource_name,
                    label: schema.resource_label,
                    module: schema.module,
                    description: schema.resource_label,
                    icon: 'folder',
                    accent: 'slate',
                    isSystem: false,
                    isChild: authoring?.extracted_schema?.is_child_table ?? false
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
  /** `?panel=comments` opens the record with its comments showing, as a mention's notification does. */
  protected readonly requestedPanel = toSignal(
    this.route.queryParamMap.pipe(map(query => query.get('panel') === 'comments' ? 'comments' as const : null)), { initialValue: null });
  protected readonly activityCollapsed = linkedSignal(() => this.requestedPanel() === null);
  protected readonly versionFormFallback = signal(false);
  protected readonly draftSchema = signal<DocumentDefinition | null>(null);
  private readonly fieldIds = new Map<string, string>();
  protected readonly attachmentDraftId = signal<string | null>(null);
  private readonly attachmentContextKey = signal<string | null>(null);
  protected readonly saving = signal(false);
  private readonly newRecordContextKey = signal<string | null>(null);
  private readonly initialDraftRecord = signal<Record<string, unknown> | null>(null);

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = this.route.snapshot.data[DEFAULT_DOCUMENT_VIEW_DATA_KEY] ? CORE_DOCUMENTS_ROUTE : APP_ROUTE;
  protected readonly workspaceRoute = APP_ROUTE;
  protected readonly defaultDocumentView = Boolean(this.route.snapshot.data[DEFAULT_DOCUMENT_VIEW_DATA_KEY]);
  protected readonly newDocumentKey = NEW_DOCUMENT_KEY;
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };
  protected readonly activeSchema = computed(() => this.draftSchema() ?? this.vm()?.schemaDocument ?? null);
  protected readonly formInitialData = computed(() => this.initialDraftRecord() ?? this.vm()?.record ?? null);
  /** What was typed into a form that failed, so trying it again does not lose it. */
  private readonly rescuedValues = signal<Record<string, unknown> | null>(null);
  protected readonly normalizedFormInitialData = computed(() =>
    this.rescuedValues() ?? normalizeDocumentRecordForForm(this.formInitialData() as Record<string, unknown> | null)
  );
  protected readonly isClientScriptDesk = computed(() => !this.defaultDocumentView && this.vm()?.documentType === 'ClientScript' && !this.vm()?.builderMode);
  protected readonly isWebPageDesk = computed(() => !this.defaultDocumentView && this.vm()?.documentType === 'WebPage' && !this.vm()?.builderMode);
  /** The user can open this record but not change it: their role only reads it, or it was shared to view. */
  protected readonly viewOnly = computed(() => this.vm()?.access?.write === false);
  /** Only a share lets the user open this record, so nothing that needs a role is offered. */
  protected readonly sharedOnly = computed(() => this.vm()?.access?.direct === false);
  protected readonly readonly = computed(() => {
    const current = this.vm();
    if (!current?.builderMode && current?.metadata?.['read_only']) return true;
    if (!current?.builderMode && Number(current?.record?.['docstatus'] ?? 0) === DOCSTATUS_SUBMITTED) {
      return true;
    }

    if (current?.builderMode || !current?.documentName) {
      return false;
    }
    if (this.viewOnly()) return true;

    const schema = this.activeSchema() as Record<string, unknown> | null;
    const metadata = (schema?.['metadata'] ?? null) as Record<string, unknown> | null;
    return Boolean(schema?.['readonly_after_save'] ?? metadata?.['readonly_after_save']);
  });
  /** The design as it is saved: record names keep using a field that was renamed. The builder keeps its own copy, as a new one would interrupt typing. */
  private readonly savedSchema = computed(() => {
    const schema = this.activeSchema();
    if (!schema) return null;
    const { autoname, fields } = extractBaobabContract(schema);
    const renamed = renameNamingFields(autoname ?? '', name => fields.some(field => field.fieldname === name)
      ? name : fields.find(field => field.field_id === this.fieldIds.get(name))?.fieldname || name);
    return renamed === (autoname ?? '') ? schema : updateSchemaDocumentMetadata(schema, { autoname: renamed });
  });
  protected readonly activeContract = computed<BaobabExtractedSchemaContract | null>(() => {
    const schema = this.savedSchema();
    return schema ? extractBaobabContract(schema) : null;
  });
  protected readonly builderMetadata = computed(() =>
    mergeRuntimeMetadataWithDocumentChoices(this.vm()?.metadata ?? null, this.documentChoices(), this.linkedFields.fields(), this.linkedFields.presets())
  );
  private readonly loadLinkedFields = effect(() => {
    if (this.vm()?.builderMode) {
      this.linkedFields.load((this.activeContract()?.fields ?? []).filter(field => field.fieldtype === 'Link').map(field => field.options ?? ''));
    }
  });
  protected readonly mediaHandler = computed(() => {
    const current = this.vm();
    if (!current || current.builderMode || this.readonly()) {
      return null;
    }
    return this.mediaService.createMediaHandler({
      documentType: current.documentType,
      documentId: current.record?.['id'] ? String(current.record['id']) : null,
      attachmentDraftId: current.record?.['id'] ? null : this.attachmentDraftId()
    });
  });
  protected readonly mediaResolver = computed(() => this.mediaService.createMediaResolver());
  protected readonly secretHandler = computed(() => {
    const current = this.vm();
    return !current || current.builderMode || this.readonly() ? null : this.secretsService.createSecretHandler(current.documentType);
  });
  protected readonly authoringAutoname = computed(() => {
    const schema = this.savedSchema() as Record<string, unknown> | null;
    return typeof schema?.['autoname'] === 'string' ? schema['autoname'] : '';
  });
  /** Fields whose value can be in a name. */
  protected readonly namingFields = computed(() => (this.activeContract()?.fields ?? [])
    .filter(field => field.fieldname && !/table|secret|password|attach|signature|html|json/i.test(field.fieldtype))
    .map(field => ({ value: field.fieldname, label: field.label })));
  protected readonly authoringTrackChanges = computed(() => {
    const schema = this.activeSchema() as Record<string, unknown> | null;
    return Boolean(schema?.['track_changes']);
  });
  protected readonly authoringTrackViews = computed(() => {
    const schema = this.activeSchema() as (Record<string, unknown> & { metadata?: Record<string, unknown> }) | null;
    return Boolean(schema?.['track_views'] ?? schema?.metadata?.['track_views']);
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
  /** Whether workflows may be set up for this document: its setting, else yes for app documents and no for the framework's own. */
  protected readonly authoringAllowWorkflow = computed(() => {
    const metadata = ((this.activeSchema() as Record<string, unknown> | null)?.['metadata'] ?? {}) as Record<string, unknown>;
    return typeof metadata['allow_workflow'] === 'boolean' ? metadata['allow_workflow'] : this.vm()?.extractedContract.module !== 'core';
  });
  protected readonly authoringSingle = computed(() => {
    const schema = this.activeSchema() as Record<string, unknown> | null;
    const metadata = (schema?.['metadata'] ?? null) as Record<string, unknown> | null;
    return Boolean(schema?.['single'] ?? metadata?.['single']);
  });
  /** A single document has one record, opened directly: no list, new record, copy or delete. */
  protected readonly isSingle = computed(() => Boolean(this.vm()?.extractedContract.single));
  protected readonly authoringIsChildTable = computed(() => {
    const schema = this.activeSchema() as Record<string, unknown> | null;
    const metadata = (schema?.['metadata'] ?? null) as Record<string, unknown> | null;
    return Boolean(schema?.['is_child_table'] ?? metadata?.['is_child_table']);
  });
  protected readonly linkDataSource = this.linkDataSourceService.dataSource;
  protected readonly linkRequestObserver = () => void 0;
  protected readonly isVersionDocument = computed(() => !this.defaultDocumentView && this.vm()?.documentType === 'Version' && !this.vm()?.builderMode);
  protected readonly showActivityPanel = computed(() => {
    const current = this.vm();
    return Boolean(current && !current.builderMode && current.documentName && current.documentType !== 'Version');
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
    return (!this.readonly() || this.viewOnly()) && !this.sharedOnly() && this.canCreateType()
      && !current.metadata?.['read_only'] && !Boolean(current.extractedContract.user_cannot_create) && !current.extractedContract.single;
  });

  constructor() {
    effect(() => {
      const frm = this.nativeForm();
      const current = this.vm();
      const allowed = this.canManageUserCredentials();
      const enabled = !!current?.record?.['client_auth_enabled'];
      const email = String(current?.record?.['email'] ?? '');
      if (!frm || current?.documentType !== 'User') return;
      untracked(() => registerUserApiFormButtons(frm, allowed && frm.get_value('email') === email, enabled,
        () => this.runUserCredentialCommand('generate'), () => this.runUserCredentialCommand('revoke')));
    });
    effect(() => {
      const frm = this.nativeForm();
      const current = this.vm();
      if (!frm || !current) return;
      const name = current.documentName;
      const governed = !!current.metadata?.['workflow'] && !!name;
      untracked(() => governed ? void this.loadWorkflow(frm, current.documentType, name!)
        : (this.workflowLoad++, this.workflowStatus.set(null), this.workflowButtons = registerWorkflowButtons(frm, null, this.workflowButtons, async () => undefined)));
    });
    void firstValueFrom(this.schemaCache.getNotificationAccess())
      .then(options => this.notifyAccess.set({ send: !!options.can_send, external: !!options.can_send_external }))
      .catch(() => undefined);
    effect(() => {
      const name = this.vm()?.documentName;
      const requested = this.assistantConversation();
      untracked(() => this.assistantOpen.set(!!name && !!requested));
    });
    effect(() => {
      this.documentDraftState.pasted();
      untracked(() => this.fillFromPaste());
    });
    effect(() => {
      const metadata = this.builderMetadata();
      untracked(() => this.scriptBridge.updateMetadata(metadata));
    });
    // On its own, so other form state changing cannot bring back the version from before a save.
    effect(() => { this.loadedVersion = this.vm()?.record?.['version']; });
    effect(() => {
      const current = this.vm();
      if (!current) {
        return;
      }
      // Only a newly loaded record or definition runs this. Other signals it reads (the builder's metadata, which
      // changes when a Link's target is picked) must not put back the saved design over unsaved builder edits.
      untracked(() => this.loadView(current));
    });
  }

  private loadView(current: NonNullable<ReturnType<typeof this.vm>>): void {
      this.draftSchema.set(current.schemaDocument);
      this.fieldIds.clear();
      const contextKey = `${current.documentType}:${current.documentName ?? 'new'}`;
      if (this.attachmentContextKey() !== contextKey) {
        this.attachmentContextKey.set(contextKey);
        this.attachmentDraftId.set(null);
      }
      if (current.record?.['id']) {
        this.attachmentDraftId.set(null);
      } else if (!this.attachmentDraftId()) {
        this.attachmentDraftId.set(randomId());
      }
      const draftContextKey = `${current.documentType}:${current.documentName ?? NEW_DOCUMENT_KEY}`;
      if (this.newRecordContextKey() !== draftContextKey) {
        this.newRecordContextKey.set(draftContextKey);
        if (!current.documentName) {
          const draft = this.documentDraftState.consumeDraft(current.documentType);
          this.initialDraftRecord.set(draft && copyableValues(current.schemaDocument, draft));
        } else {
          this.initialDraftRecord.set(null);
        }
      }
      const fingerprint = buildDocumentRecordFingerprint(
        normalizeDocumentRecordForForm(this.formInitialData() as Record<string, unknown> | null),
        current.extractedContract.fields
      );
      this.savedFormFingerprint.set(fingerprint);
      this.currentFormFingerprint.set(fingerprint);
      this.rescuedValues.set(null);
      this.scriptBridge.mount(current.documentType, current.documentName, this.builderMetadata(), () => this.reload$.next());
  }

  protected toggleActivityCollapsed(): void {
    this.activityCollapsed.update(current => !current);
  }

  protected toggleDocumentSettings(): void {
    this.documentSettingsOpen.update(current => !current);
  }

  /** {@code activateFromDesk} reads as "Activate from desk". */
  protected actionLabel(action: BaobabDocumentAction): string {
    const words = action.method.replace(/([a-z0-9])([A-Z])/g, '$1 $2').replace(/_/g, ' ').trim().toLowerCase();
    return words.charAt(0).toUpperCase() + words.slice(1);
  }

  protected runAction(action: BaobabDocumentAction): void {
    const current = this.vm();
    if (!current?.documentName || this.runningAction()) return;
    this.runningAction.set(action.method);
    this.http.callMethod(current.documentType, current.documentName, action.method, {}).subscribe({
      next: result => {
        this.runningAction.set(null);
        const message = typeof (result as Record<string, unknown> | null)?.['message'] === 'string'
          ? String((result as Record<string, unknown>)['message'])
          : 'Done.';
        this.overlay.showSuccess(this.actionLabel(action), message);
        this.reload$.next();
      },
      // The error interceptor has already shown why.
      error: () => this.runningAction.set(null)
    });
  }

  protected readonly actionChoices = computed<MenuChoice[]>(() => (this.runnableActions() ?? []).map(action =>
    ({ label: this.actionLabel(action), icon: 'play', run: () => this.runAction(action) })));

  protected readonly optionChoices = computed<MenuChoice[]>(() => {
    const current = this.vm();
    const saved = !!current?.documentName;
    const create = this.canCreateNewRecord();
    const single = this.isSingle();
    return [
      { label: 'New Record', icon: 'plus', show: create, run: () => this.createNewRecord() },
      { label: 'Duplicate', icon: 'layers', show: saved && create, run: () => this.duplicateRecord() },
      { label: 'Copy', icon: 'copy', show: saved && !single, run: () => this.copyRecord() },
      { label: 'Open List', icon: 'list', show: !single, run: () => this.router.navigate(this.listRouteLink(), { queryParams: this.listQuery() }) },
      { label: 'Notify', icon: 'bell', show: saved && !single && this.notifyAccess().send, run: () => this.notifyAboutRecord() },
      { label: 'Copy Link', icon: 'arrow-right', run: () => this.copyRecordLink() },
      { label: 'Delete', icon: 'trash', danger: true, show: saved && !single && !this.readonly() && current?.access?.delete !== false,
        run: () => this.deleteCurrentRecord() }
    ];
  });

  /** Whether this user may send notifications, and beyond the inbox; loaded once per view. */
  protected readonly notifyAccess = signal<{ send: boolean; external: boolean }>({ send: false, external: false });

  protected async notifyAboutRecord(): Promise<void> {
    const frm = this.nativeForm();
    const current = this.vm();
    if (!frm || !current?.documentName) return;
    const title = String(current.record?.['subject'] ?? current.record?.['title'] ?? current.documentName);
    const request = await promptNotify(frm, current.documentType, current.documentName, title, this.notifyAccess().external);
    if (!request) return;
    try {
      await firstValueFrom(this.http.sendNotification(request));
      this.overlay.showSuccess('Notification sent', `Sent to ${request.recipients.length === 1 ? '1 recipient' : request.recipients.length + ' recipients'}.`);
    } catch {
      // The HTTP interceptor already shows why it was refused.
    }
  }

  protected copyRecordLink(): void {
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
    this.documentDraftState.clearDraft(current.documentType);
    this.router.navigate(['/', this.deskRoute, this.appRoute, current.documentType, 'new']);
  }

  protected async copyRecord(): Promise<void> {
    const current = this.vm();
    if (!current?.record) return;
    await copyRecord(current.schemaDocument, current.documentType, current.record);
    this.overlay.showSuccess('Copied', 'Paste it on any Desk page to fill a new one.');
  }

  protected duplicateRecord(): void {
    const current = this.vm();
    if (!current?.record) {
      return;
    }

    this.documentDraftState.setCopyDraft(current.documentType, current.record);
    this.router.navigate(['/', this.deskRoute, this.appRoute, current.documentType, 'new']);
  }

  protected deleteCurrentRecord(): void {
    const current = this.vm();
    const documentName = current?.documentName;
    if (!current || !documentName || this.readonly()) {
      return;
    }

    this.overlay.confirm(`Delete ${current.resourceLabel} "${current.record?.['name'] ?? documentName}"?`).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }

      this.http.deleteDocument(current.documentType, documentName).subscribe({
        next: () => {
          this.refreshWorkspaceForSecuritySensitiveChange(current.documentType);
          this.overlay.showSuccess('Record Deleted', `${current.resourceLabel} was deleted.`);
          this.router.navigate(this.listRouteLink());
        }
      });
    });
  }

  protected onSchemaChange(document: DocumentDefinition): void {
    this.activeContract()?.fields.forEach(field => field.fieldname && this.fieldIds.set(field.fieldname, field.field_id));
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

  protected updateTrackViews(value: boolean): void {
    const schema = this.activeSchema();
    if (schema) this.draftSchema.set(updateSchemaDocumentMetadata(schema, { track_views: value }));
  }

  protected updateReadonlyAfterSave(value: boolean): void {
    const schema = this.activeSchema();
    if (!schema) {
      return;
    }
    this.draftSchema.set(updateSchemaDocumentMetadata(schema, { readonly_after_save: value }));
  }

  protected updateUserCannotCreate(value: boolean): void {
    this.setDocumentFlag('user_cannot_create', value);
  }

  /** Sets one of the document's yes/no settings in the design being edited. */
  /** The tree settings kept in the form's metadata, or null when records do not form a tree. */
  protected readonly authoringTree = computed<BaobabTreeSettings | null>(() => {
    const metadata = ((this.activeSchema() as Record<string, unknown> | null)?.['metadata'] ?? {}) as Record<string, unknown>;
    const tree = metadata['tree'] as BaobabTreeSettings | null | undefined;
    return tree?.parent_field ? tree : null;
  });

  protected updateTree(tree: BaobabTreeSettings | null): void {
    const schema = this.activeSchema();
    if (schema) this.draftSchema.set(updateSchemaDocumentMetadata(schema, { tree }));
  }

  protected setDocumentFlag(key: string, value: boolean): void {
    const schema = this.activeSchema();
    if (schema) this.draftSchema.set(updateSchemaDocumentMetadata(schema, { [key]: value }));
  }

  protected updateSingle(value: boolean): void {
    const schema = this.activeSchema();
    if (!schema) {
      return;
    }
    this.draftSchema.set(updateSchemaDocumentMetadata(schema, { single: value }));
  }

  protected updateIsChildTable(value: boolean): void {
    const schema = this.activeSchema();
    if (!schema) {
      return;
    }

    if (!value && this.authoringIsChildTable()) {
      return;
    }

    this.draftSchema.set(updateSchemaDocumentMetadata(schema, { is_child_table: value }));
  }

  /** Asked by the router before leaving the form: unsaved edits are kept unless the person chooses to drop them. */
  async canLeave(): Promise<boolean> {
    if (this.saving() || this.readonly() || !this.hasUnsavedChanges()) return true;
    return firstValueFrom(this.overlay.confirm('Leave without saving? Your changes to this record will be lost.', 'Unsaved changes'));
  }

  /** Closing or reloading the tab with unsaved edits asks the browser to confirm. */
  protected beforeUnload(event: BeforeUnloadEvent): void {
    if (!this.readonly() && this.hasUnsavedChanges()) event.preventDefault();
  }

  protected onFormAction(event: VfRendererButtonEvent): void {
    const current = this.vm();
    if (!current || this.readonly() || this.saving()) {
      return;
    }
    const payload = {
      ...event.rawData,
      ...(current.record?.['id']
        ? { version: this.loadedVersion }
        : { [BAOBAB_ATTACHMENT_DRAFT_ID_FIELD]: this.attachmentDraftId() })
    };

    this.saving.set(true);
    this.facade.saveDocument(current.documentType, current.documentName, payload).subscribe({
      next: saved => {
        this.saving.set(false);
        // The screen moved to another record while this saved: the answer belongs to the record it saved, so it
        // only updates the cache and must not change the version or fingerprints of the one now open.
        const now = this.vm();
        if (now?.documentType !== current.documentType || now?.documentName !== current.documentName) {
          if (typeof saved['name'] === 'string') this.facade.primeDocument(current.documentType, saved);
          this.overlay.showSuccess('Document Saved', `${current.resourceLabel} was saved successfully.`);
          return;
        }
        this.attachmentDraftId.set(null);
        this.loadedVersion = saved['version'];
        this.refreshWorkspaceForSecuritySensitiveChange(current.documentType);
        if (current.documentType === BRANDING_DOCUMENT_TYPE) void this.branding.load(true);
        if (current.documentType === AI_SETTINGS_DOCUMENT_TYPE) void this.assistant.loadStatus(true);
        const fingerprint = buildDocumentRecordFingerprint(saved, current.extractedContract.fields);
        this.savedFormFingerprint.set(fingerprint);
        this.currentFormFingerprint.set(fingerprint);
        this.overlay.showSuccess('Document Saved', `${current.resourceLabel} was saved successfully.`);

        if (typeof saved['name'] === 'string' && current.documentName !== saved['name']) {
          this.facade.primeDocument(current.documentType, saved);
          const path = ['/', this.deskRoute, this.appRoute, current.documentType, saved['name']];
          const chat = !current.documentName && this.assistantOpen() ? this.assistantChat() : null;
          if (!chat) {
            this.router.navigate(path);
            return;
          }
          // The chat about the new record continues beside the saved record.
          this.assistant.attach(chat, saved['name']).subscribe({
            next: () => this.router.navigate(path, { queryParams: { assistant: chat } }),
            error: () => this.router.navigate(path)
          });
        }
      },
      error: (error: unknown) => {
        this.saving.set(false);
        const now = this.vm();
        if (now?.documentType !== current.documentType || now?.documentName !== current.documentName) return;
        if (isRecordConflict(error)) this.offerLatestRecord();
      }
    });
  }

  /** Keeps the person's edits on screen until they choose to load what was saved meanwhile. */
  protected offerLatestRecord(): void {
    this.overlay.confirm(RECORD_CONFLICT_MESSAGE, RECORD_CONFLICT_TITLE).subscribe(load => {
      if (load) this.reload$.next();
    });
  }

  protected onFormChange(event: VfRendererChangeEvent): void {
    this.formValues = (event.data ?? {}) as Record<string, unknown>;
    this.currentFormFingerprint.set(
      buildDocumentRecordFingerprint(event.data as Record<string, unknown>, this.vm()?.extractedContract.fields ?? [])
    );
  }

  protected rescueFormValues(): void {
    this.rescuedValues.set(this.hasUnsavedChanges() ? { ...this.formValues } : null);
  }

  protected readonly designSaves = signal(0);

  protected saveAuthoring(): void {
    const current = this.vm();
    const schema = this.savedSchema();
    const contract = this.activeContract();
    if (!current || !schema || !contract) {
      return;
    }

    const request: BaobabDocumentAuthoringRequest = {
      vant_schema: schema,
      extracted_schema: contract,
      client_script: null
    };

    this.saving.set(true);
    this.facade.saveAuthoring(current.documentType, request).subscribe({
      next: () => {
        this.facade.invalidate(current.documentType);
        this.designSaves.update(count => count + 1);
        this.saving.set(false);
        this.refreshWorkspaceForSecuritySensitiveChange(current.documentType);
        this.overlay.showSuccess('Authoring Saved', 'The runtime schema was refreshed.');
      },
      error: () => this.saving.set(false)
    });
  }

  ngOnDestroy(): void {
    this.scriptBridge.unmount();
  }

  /** A real state only: the record's own status, or submitted or cancelled. New records already say "New". */
  protected documentStatusLabel(): string | null {
    const current = this.vm();
    if (!current) {
      return null;
    }
    if (current.builderMode) {
      return 'Dev Mode';
    }
    if (this.isNewRecord()) {
      return null;
    }
    const docstatus = Number(current.record?.['docstatus'] ?? 0);
    if (docstatus === DOCSTATUS_SUBMITTED) {
      return 'Submitted';
    }
    if (docstatus === DOCSTATUS_CANCELLED) {
      return 'Cancelled';
    }
    const status = current.record?.['status'];
    return typeof status === 'string' && status.trim() ? status : null;
  }

  /** Link fields and the document each points to, so activity can show a linked record's name, not its id. */
  protected readonly linkTargets = computed(() => Object.fromEntries(
    (this.vm()?.extractedContract.fields ?? [])
      .filter(field => field.fieldtype.toLowerCase() === 'link' && field.options?.trim())
      .map(field => [field.fieldname, String(field.options).trim()] as const)));
  protected readonly fieldLabels = computed(() => Object.fromEntries(
    (this.vm()?.extractedContract.fields ?? []).map(field => [field.fieldname, field.label] as const)
  ));

  protected moduleLabel(): string {
    return this.shellState.moduleLabel(this.vm()?.extractedContract.module) || 'Workspace';
  }

  protected moduleRouteLink(): string[] {
    return ['/', this.deskRoute, 'module', this.vm()?.extractedContract.module ?? 'core'];
  }

  private refreshWorkspaceForSecuritySensitiveChange(documentType: string): void {
    if (['RolePermission', 'Role', 'User', 'WebPage', 'InstalledApp'].includes(documentType)) {
      this.shellState.refreshWorkspace();
    }
  }

  /** The list's page, filters and search as it was last left, so going back returns there. */
  protected listQuery(): Record<string, string> {
    return this.isSingle() ? {} : this.listPlaces.of(this.vm()?.documentType ?? '');
  }

  protected listRouteLink(): string[] {
    // A single document has no list; its form opens from the module.
    if (this.isSingle()) {
      return this.moduleRouteLink();
    }
    return ['/', this.deskRoute, this.appRoute, this.vm()?.documentType ?? 'Task'];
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
    return String(value ?? '');
  }

  protected versionDocumentLink(): string[] | null {
    const documentType = this.versionMetaValueRaw('ref_type');
    const name = this.versionMetaValueRaw('ref_id');
    if (!documentType || !name) {
      return null;
    }
    return ['/', this.deskRoute, this.appRoute, documentType, name];
  }

  protected currentDocumentId(): string | null {
    const value = this.vm()?.record?.['id'];
    return value === null || value === undefined || value === '' ? null : String(value);
  }

  /** A paste into a new form that is already open keeps what was typed in the other fields. */
  private fillFromPaste(): void {
    const current = this.vm();
    const form = this.nativeForm();
    const draft = current && !current.documentName && form ? this.documentDraftState.consumeDraft(current.documentType) : null;
    if (!draft) return;
    Object.entries(copyableValues(current!.schemaDocument, draft)).forEach(([field, value]) => form!.set_value(field, value));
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
    return this.versionMetaValueRaw('ref_type') === CLIENT_SCRIPT_DOCUMENT_TYPE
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

/**
 * A suggested table replaces its rows, but the assistant only sends the cells it was shown. A suggested row that names
 * an existing row's id keeps that row's other cells, such as ones hidden from the assistant, so applying a suggestion
 * never erases them.
 */
export function mergeSuggestedRows(values: Record<string, unknown>, current: (field: string) => unknown): Record<string, unknown> {
  // A suggestion can add rows and change the rows it names, by id or row name. It never removes a row or the cells a
  // suggested row does not mention, so values hidden from the assistant are not erased; people remove rows themselves.
  const merged: Record<string, unknown> = { ...values };
  for (const [field, value] of Object.entries(values)) {
    const existing = current(field);
    if (!Array.isArray(value) || !Array.isArray(existing)) continue;
    const key = (row: Record<string, unknown>) => row['id'] ?? row['name'];
    const byKey = new Map<string, Record<string, unknown>>();
    for (const row of existing) {
      if (!row || typeof row !== 'object') continue;
      const cells = row as Record<string, unknown>;
      for (const k of [cells['id'], cells['name']]) if (k != null) byKey.set(String(k), cells);
    }
    const used = new Set<Record<string, unknown>>();
    const rows = value.map(row => {
      if (!row || typeof row !== 'object') return row;
      const k = key(row as Record<string, unknown>);
      const before = k == null ? undefined : byKey.get(String(k));
      if (!before) return row;
      used.add(before);
      return { ...before, ...(row as Record<string, unknown>), id: before['id'] ?? (row as Record<string, unknown>)['id'] };
    });
    for (const row of existing) if (row && typeof row === 'object' && !used.has(row as Record<string, unknown>)) rows.push(row);
    merged[field] = rows;
  }
  return merged;
}
