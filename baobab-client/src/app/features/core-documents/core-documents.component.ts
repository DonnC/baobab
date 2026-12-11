import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, forkJoin, map, of, switchMap } from 'rxjs';

import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { APP_ROUTE, CUSTOMIZE_ROUTE, DESK_ROUTE, DEV_MODE_QUERY_PARAM, DEV_MODE_VALUE } from '../../utils/constants/routes.const';
import { canCustomizeDocument, childDocumentNames, resolveDocumentPermission, resolveModulePermission } from '../../utils/helpers/workspace-catalog.helper';
import { ShellStateService } from '../shell/shell-state.service';

interface CoreDocumentCard {
  documentType: string;
  module: string;
  isVirtual: boolean;
  label: string;
  description: string;
  icon: string;
  isChild: boolean;
  canRead: boolean;
  canCreate: boolean;
  canDesign: boolean;
  canCustomize: boolean;
}

@Component({
  selector: 'app-core-documents',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './core-documents.component.html'
})
export class CoreDocumentsComponent {
  private readonly shellState = inject(ShellStateService);
  private readonly schemaCache = inject(SchemaCacheService);

  protected readonly vm = toSignal(
    this.shellState.status$.pipe(
      switchMap(status =>
        forkJoin(
          status.loaded_document_types.map(documentType =>
            this.schemaCache.getSchema(documentType).pipe(catchError(() => of(null)))
          )
        ).pipe(
          map(schemas => {
            const loaded = schemas.filter((schema): schema is BaobabResourceDefinition => schema !== null);
            const children = childDocumentNames(loaded);
            return {
              title: 'Documents',
              canDesignAny: loaded.some(schema => resolveModulePermission(status, schema.module).design),
              documents: loaded
                .map(schema => {
                  const permission = resolveDocumentPermission(status, schema.resource_name);
                  return {
                    documentType: schema.resource_name,
                    module: schema.module,
                    isVirtual: Boolean(schema.virtual_document),
                    label: schema.resource_label,
                    description: '',
                    icon: this.resolveIcon(schema),
                    isChild: children.has(schema.resource_name) || this.isChildTable(schema),
                    canRead: permission.read,
                    canCreate: permission.create && !Boolean(schema.user_cannot_create) && !schema.single,
                    canDesign: permission.design,
                    canCustomize: canCustomizeDocument(schema.resource_name, schema.module, status)
                  } satisfies CoreDocumentCard;
                })
                .filter(document => document.canRead || document.canDesign)
                .sort((left, right) => left.label.localeCompare(right.label))
            };
          })
        )
      )
    ),
    { initialValue: { title: 'Documents', canDesignAny: false, documents: [] as CoreDocumentCard[] } }
  );

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly pageTitle = computed(() => this.vm().title);
  protected readonly builderQuery = { [DEV_MODE_QUERY_PARAM]: DEV_MODE_VALUE };
  protected readonly customizeRoute = CUSTOMIZE_ROUTE;
  protected readonly query = signal('');

  /** Document types by app, apps first and the framework's own last, narrowed by the search. */
  protected readonly groups = computed(() => {
    const query = this.query().trim().toLowerCase();
    const matching = this.vm().documents.filter(document => !query
      || `${document.label} ${document.documentType} ${this.shellState.moduleLabel(document.module)}`.toLowerCase().includes(query));
    const modules = [...new Set(matching.map(document => document.module))]
      .sort((left, right) => (left === 'core' ? 1 : 0) - (right === 'core' ? 1 : 0)
        || this.shellState.moduleLabel(left).localeCompare(this.shellState.moduleLabel(right)));
    return modules.map(module => ({
      module,
      label: this.shellState.moduleLabel(module),
      documents: matching.filter(document => document.module === module)
    }));
  });

  private resolveIcon(schema: BaobabResourceDefinition): string {
    if (/webpage/i.test(schema.resource_name)) {
      return 'app-window';
    }
    if (/exception/i.test(schema.resource_name)) {
      return 'file-archive';
    }
    if (/role|permission|user/i.test(schema.resource_name)) {
      return 'users';
    }
    if (/file/i.test(schema.resource_name)) {
      return 'hard-drive';
    }
    if (/version/i.test(schema.resource_name)) {
      return 'arrow-up-down';
    }
    if (/scheduledjob/i.test(schema.resource_name)) {
      return 'calendar-clock';
    }
    if (/systemmetric/i.test(schema.resource_name)) {
      return 'activity';
    }
    if (/backgroundjob/i.test(schema.resource_name)) {
      return 'timer';
    }
    if (/clientscript/i.test(schema.resource_name)) {
      return 'file-code-2';
    }
    return schema.virtual_document ? 'database' : 'book-open';
  }

  private isChildTable(schema: BaobabResourceDefinition): boolean {
    return schema.fields.some(field =>
      ['parent', 'parenttype', 'parentfield', 'idx'].includes(field.fieldname)
    );
  }
}
