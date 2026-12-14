import { Injectable, computed, signal } from '@angular/core';

import { RequestContext } from '../../data-access/models/baobab-api.models';
import { STORAGE_CONTEXT_KEY } from '../../utils/constants/local-storage.const';
import { DEFAULT_TENANT_ID } from '../../utils/constants/ui-shell.const';
import { readJsonStorage, writeJsonStorage } from '../../utils/helpers/storage.helper';

const DEFAULT_CONTEXT: RequestContext = {
  tenantId: DEFAULT_TENANT_ID,
  actor: '',
  accessToken: null
};

@Injectable({ providedIn: 'root' })
export class RequestContextService {
  private readonly state = signal<RequestContext>(
    this.normalizeContext(readJsonStorage<RequestContext>(STORAGE_CONTEXT_KEY, DEFAULT_CONTEXT))
  );

  readonly context = computed(() => this.state());
  readonly tenantId = computed(() => this.state().tenantId);
  readonly actor = computed(() => this.state().actor);
  readonly accessToken = computed(() => this.state().accessToken);
  /** Signed in through the browser session cookie rather than a token this page holds. */
  readonly browserSession = signal(false);

  startBrowserSession(actor: string): void {
    this.browserSession.set(true);
    this.updateContext({ actor, accessToken: null });
  }

  endBrowserSession(): void {
    this.browserSession.set(false);
    this.clearToken();
  }

  updateContext(patch: Partial<RequestContext>): void {
    this.state.update(current => {
      const next = { ...current, ...patch };
      if (patch.tenantId && patch.tenantId !== current.tenantId && !patch.accessToken) {
        next.accessToken = null;
        next.actor = '';
      }
      writeJsonStorage(STORAGE_CONTEXT_KEY, { tenantId: next.tenantId, actor: '', accessToken: null });
      return next;
    });
  }

  clearToken(): void {
    this.updateContext({ accessToken: null, actor: '' });
  }

  private normalizeContext(context: RequestContext): RequestContext {
    // Never restore a bearer token or trusted actor from browser storage.
    const next = { tenantId: typeof context?.tenantId === 'string' && context.tenantId ? context.tenantId : DEFAULT_TENANT_ID,
      actor: '', accessToken: null };
    writeJsonStorage(STORAGE_CONTEXT_KEY, next);
    return next;
  }
}
