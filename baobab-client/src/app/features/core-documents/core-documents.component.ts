import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, forkJoin, map, of, switchMap } from 'rxjs';

import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { resolveDocumentPermission } from '../../utils/helpers/workspace-catalog.helper';
import { ShellStateService } from '../shell/shell-state.service';

interface CoreDocumentCard {
  documentType: string;
  label: string;
  description: string;
  icon: string;
  isChild: boolean;
  canRead: boolean;
  canCreate: boolean;
  canDesign: boolean;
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
          map(schemas => ({
            title: 'Documents',
            documents: schemas
              .filter((schema): schema is BaobabResourceDefinition => schema !== null && schema.module === 'core')
              .map(schema => {
                const permission = resolveDocumentPermission(status, schema.resource_name);
                return {
                  documentType: schema.resource_name,
                  label: schema.resource_label,
                  description: schema.virtual_document
                    ? 'Virtual core document.'
                    : 'Core framework document available for inspection and authoring.',
                  icon: this.resolveIcon(schema),
                  isChild: this.isChildTable(schema),
                  canRead: permission.read,
                  canCreate: permission.create && !Boolean(schema.user_cannot_create),
                  canDesign: permission.design
                } satisfies CoreDocumentCard;
              })
              .sort((left, right) => left.label.localeCompare(right.label))
          }))
        )
      )
    ),
    { initialValue: { title: 'Documents', documents: [] as CoreDocumentCard[] } }
  );

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly pageTitle = computed(() => this.vm().title);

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
