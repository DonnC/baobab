import { Injectable, inject, signal } from '@angular/core';

import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { FilterPresets, LinkedFields } from '../../utils/helpers/document-runtime-metadata.helper';

/** Types a field never copies from a linked record. */
const NOT_COPIED = new Set(['secret', 'table']);

/**
 * Field names of the documents a form links to, for the builder's Fill From, and the ready-made limits on which of
 * their records a Link may choose (groups only, or no groups, for a tree with a group field). Each is asked for once.
 */
@Injectable()
export class LinkedFieldsService {
  private readonly schemas = inject(SchemaCacheService);
  private readonly asked = new Set<string>();
  private readonly loaded = signal<LinkedFields>({});
  readonly fields = this.loaded.asReadonly();
  private readonly limits = signal<FilterPresets>({});
  readonly presets = this.limits.asReadonly();

  load(documentTypes: string[]): void {
    for (const type of documentTypes.filter(name => name && !this.asked.has(name))) {
      this.asked.add(type);
      this.schemas.getSchema(type, true).subscribe({
        next: schema => {
          const group = schema.tree?.group_field;
          if (group) {
            this.limits.update(known => ({ ...known, [type]: [
              { label: 'Groups only', filters: { [group]: 1 } },
              { label: 'Only records that are not groups', filters: { [group]: 0 } }
            ] }));
          }
          this.loaded.update(known => ({
          ...known,
          [type]: [
            { value: 'name', label: 'Name' },
            ...schema.fields.filter(field => !NOT_COPIED.has(field.fieldtype.toLowerCase()))
              .map(field => ({ value: field.fieldname, label: field.label, type: field.fieldtype }))
          ]
        }));
        },
        error: () => undefined // The builder then takes a typed name.
      });
    }
  }
}
