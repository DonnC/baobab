import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import type { VfSecretHandler } from 'vant-flow';

import { SECRET_STAGE_PATH } from '../../utils/constants/api-endpoints.const';

/**
 * Secret (Password) fields: what a person types is staged on the server as soon as they leave the field, and the form
 * only holds the returned token until the record is saved. The value itself never enters form data or scripts.
 */
@Injectable({ providedIn: 'root' })
export class BaobabSecretsService {
  private readonly http = inject(HttpClient);

  createSecretHandler(documentType: string): VfSecretHandler {
    return {
      save: async (value, context) => {
        const field = context.table ? `${context.table.fieldname}.${context.fieldname}` : context.fieldname;
        const { ref } = await firstValueFrom(this.http.post<{ ref: string }>(SECRET_STAGE_PATH, { documentType, field, value }));
        return { isSet: true, ref };
      },
      // Saving the record with an empty field clears the stored value.
      clear: () => null
    };
  }
}
