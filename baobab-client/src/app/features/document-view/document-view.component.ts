import { JsonPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { combineLatest, map, switchMap } from 'rxjs';
import { DocumentDefinition, VfRendererButtonEvent } from 'vant-flow';

import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { EmptyStateComponent } from '../../shared/ui/empty-state/empty-state.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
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
import { ActivityPanelComponent } from './activity-panel/activity-panel.component';
import { BaobabScriptBridgeService } from './baobab-script-bridge.service';
import { DocumentViewFacade } from './document-view.facade';
import { VantWrapperComponent } from './vant-wrapper/vant-wrapper.component';

@Component({
  selector: 'app-document-view',
  imports: [
    JsonPipe,
    StatusBadgeComponent,
    VantWrapperComponent,
    ActivityPanelComponent,
    EmptyStateComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './document-view.component.html'
})
export class DocumentViewComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly facade = inject(DocumentViewFacade);
  private readonly overlay = inject(OverlayManagerService);
  private readonly scriptBridge = inject(BaobabScriptBridgeService);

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

  protected readonly contractOpen = signal(true);
  protected readonly draftSchema = signal<DocumentDefinition | null>(null);
  protected readonly draftClientScript = signal<string | null>(null);
  protected readonly saving = signal(false);

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly newDocumentKey = NEW_DOCUMENT_KEY;
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };
  protected readonly activeSchema = computed(() => this.draftSchema() ?? this.vm()?.schemaDocument ?? null);
  protected readonly activeContract = computed<BaobabExtractedSchemaContract | null>(() => {
    const schema = this.activeSchema();
    return schema ? extractBaobabContract(schema) : null;
  });

  constructor() {
    effect(() => {
      const current = this.vm();
      if (!current) {
        return;
      }

      this.draftSchema.set(current.schemaDocument);
      this.draftClientScript.set(current.detachedClientScript);
      this.scriptBridge.mount(current.doctype, current.documentName, current.metadata);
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
    if (!current) {
      return;
    }

    this.saving.set(true);
    this.facade.saveDocument(current.doctype, current.documentName, event.rawData).subscribe({
      next: saved => {
        this.saving.set(false);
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
}
