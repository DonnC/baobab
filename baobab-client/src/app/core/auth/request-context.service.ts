import { Injectable, computed, signal } from '@angular/core';

import { RequestContext } from '../../data-access/models/baobab-api.models';
import { STORAGE_CONTEXT_KEY } from '../../utils/constants/local-storage.const';
import { readJsonStorage, writeJsonStorage } from '../../utils/helpers/storage.helper';

const DEFAULT_CONTEXT: RequestContext = {
  tenantId: 'tenant-alpha',
  actor: 'developer@baobab.local',
  accessToken: null
};

@Injectable({ providedIn: 'root' })
export class RequestContextService {
  private readonly state = signal<RequestContext>(
    readJsonStorage<RequestContext>(STORAGE_CONTEXT_KEY, DEFAULT_CONTEXT)
  );

  readonly context = computed(() => this.state());
  readonly tenantId = computed(() => this.state().tenantId);
  readonly actor = computed(() => this.state().actor);
  readonly accessToken = computed(() => this.state().accessToken);

  updateContext(patch: Partial<RequestContext>): void {
    this.state.update(current => {
      const next = { ...current, ...patch };
      writeJsonStorage(STORAGE_CONTEXT_KEY, next);
      return next;
    });
  }

  clearToken(): void {
    this.updateContext({ accessToken: null });
  }
}
