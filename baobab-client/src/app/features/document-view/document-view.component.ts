import { JsonPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, combineLatest, forkJoin, map, of, switchMap } from 'rxjs';
import { DocumentDefinition, VfRendererButtonEvent } from 'vant-flow';

import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { EmptyStateComponent } from '../../shared/ui/empty-state/empty-state.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import { LucideAngularModule, LUCIDE_ICONS, LucideIconProvider, Save, MoreVertical, Code, FolderOpen } from 'lucide-angular';

const icons = { Save, MoreVertical, Code, FolderOpen };

import {
  BaobabDocTypeAuthoringRequest,
  BaobabExtractedSchemaContract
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
import { BaobabMediaService } from './baobab-media.service';
import { BaobabScriptBridgeService } from './baobab-script-bridge.service';
import { DocumentScriptEditorComponent } from './document-script-editor.component';
import { DocumentViewFacade } from './document-view.facade';
import { VantWrapperComponent } from './vant-wrapper/vant-wrapper.component';
import { ShellStateService } from '../shell/shell-state.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';

@Component({
  selector: 'app-document-view',
  imports: [
    JsonPipe,
    StatusBadgeComponent,
    VantWrapperComponent,
    DocumentScriptEditorComponent,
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
  private readonly overlay = inject(OverlayManagerService);
  private readonly scriptBridge = inject(BaobabScriptBridgeService);
  private readonly shellState = inject(ShellStateService);
  private readonly schemaCache = inject(SchemaCacheService);
  private readonly mediaService = inject(BaobabMediaService);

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
  private readonly documentChoices = toSignal(
    this.shellState.status$.pipe(
      switchMap(status => {
        if (status.loaded_doctypes.length === 0) {
          return of([]);
        }

        return forkJoin(
          status.loaded_doctypes.map(doctype =>
            this.schemaCache.getSchema(doctype).pipe(catchError(() => of(null)))
          )
        ).pipe(
          map(schemas =>
            schemas
              .filter((schema): schema is NonNullable<(typeof schemas)[number]> => schema !== null)
              .map(
                schema =>
                  ({
                    doctype: schema.resource_name,
                    label: schema.resource_label,
                    module: schema.module,
                    description: schema.resource_label,
                    icon: 'folder',
                    accent: 'slate',
                    isSystem: false
                  }) satisfies WorkspaceDocumentSummary
              )
          )
        );
      })
    ),
    { initialValue: [] }
  );

  protected readonly contractOpen = signal(false);
  protected readonly draftSchema = signal<DocumentDefinition | null>(null);
  protected readonly draftClientScript = signal<string | null>(null);
  protected readonly attachmentDraftId = signal<string | null>(null);
  private readonly attachmentContextKey = signal<string | null>(null);
  protected readonly saving = signal(false);

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly newDocumentKey = NEW_DOCUMENT_KEY;
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };
  protected readonly activeSchema = computed(() => this.draftSchema() ?? this.vm()?.schemaDocument ?? null);
  protected readonly readonly = computed(() => {
    const current = this.vm();
    return !current?.builderMode && Number(current?.record?.['docstatus'] ?? 0) === DOCSTATUS_SUBMITTED;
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

  constructor() {
    effect(() => {
      const current = this.vm();
      if (!current) {
        return;
      }

      this.draftSchema.set(current.schemaDocument);
      this.draftClientScript.set(current.detachedClientScript);
      const contextKey = `${current.doctype}:${current.documentName ?? 'new'}`;
      if (this.attachmentContextKey() !== contextKey) {
        this.attachmentContextKey.set(contextKey);
        this.attachmentDraftId.set(null);
      }
      if (current.record?.['id']) {
        this.attachmentDraftId.set(null);
      } else if (!this.attachmentDraftId()) {
        this.attachmentDraftId.set(crypto.randomUUID());
      }
      this.scriptBridge.mount(current.doctype, current.documentName, this.builderMetadata());
    });
  }

  protected toggleContract(): void {
    this.contractOpen.update(current => !current);
  }

  protected onSchemaChange(document: DocumentDefinition): void {
    this.draftSchema.set(document);
  }

  protected onClientScriptChange(script: string): void {
    this.draftClientScript.set(script);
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
        this.overlay.showSuccess('Document Saved', `${current.resourceLabel} was saved successfully.`);

        if (!current.documentName && typeof saved['name'] === 'string') {
          this.router.navigate(['/', this.deskRoute, this.appRoute, current.doctype, saved['name']]);
        }
      },
      error: () => this.saving.set(false)
    });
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
      client_script: this.draftClientScript()
        ? {
          script: this.draftClientScript() ?? '',
          enabled: true,
          version: '1'
        }
        : null
    };

    this.saving.set(true);
    this.facade.saveAuthoring(current.doctype, request).subscribe({
      next: () => {
        this.facade.invalidate(current.doctype);
        this.saving.set(false);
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

  protected documentStatusTone(): 'success' | 'warning' | 'neutral' {
    return /done|complete|approved|active/i.test(this.documentStatusLabel())
      ? 'success'
      : /pending|draft|review|dev/i.test(this.documentStatusLabel())
        ? 'warning'
        : 'neutral';
  }

  protected moduleLabel(): string {
    return this.vm()?.extractedContract.module.replace(/[-_]/g, ' ').toUpperCase() ?? 'WORKSPACE';
  }
}
