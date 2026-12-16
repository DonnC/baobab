import { Injectable, inject, signal } from '@angular/core';

import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { LinkedFields } from '../../utils/helpers/document-runtime-metadata.helper';

/** Types a field never copies from a linked record. */
const NOT_COPIED = new Set(['secret', 'table']);

/** Field names of the documents a form links to, for the builder's Fill From. Each is asked for once. */
@Injectable()
export class LinkedFieldsService {
  private readonly schemas = inject(SchemaCacheService);
  private readonly asked = new Set<string>();
  private readonly loaded = signal<LinkedFields>({});
  readonly fields = this.loaded.asReadonly();

  load(documentTypes: string[]): void {
    for (const type of documentTypes.filter(name => name && !this.asked.has(name))) {
      this.asked.add(type);
      this.schemas.getSchema(type, true).subscribe({
        next: schema => this.loaded.update(known => ({
          ...known,
          [type]: [
            { value: 'name', label: 'Name' },
            ...schema.fields.filter(field => !NOT_COPIED.has(field.fieldtype.toLowerCase()))
              .map(field => ({ value: field.fieldname, label: field.label, type: field.fieldtype }))
          ]
        })),
        error: () => undefined // The builder then takes a typed name.
      });
    }
  }
}
