import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom, of, throwError } from 'rxjs';

import { RequestContextService } from '../../core/auth/request-context.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { RecordSharingService } from '../sharing/record-sharing.service';
import { BaobabMediaService } from './baobab-media.service';
import { DocumentViewFacade } from './document-view.facade';

describe('Opening a record', () => {
  const closed = () => throwError(() => new HttpErrorResponse({ status: 403 }));
  const setup = (over: {
    access?: unknown;
    record?: unknown;
    single?: boolean;
  }) => {
    const schema = { resource_name: 'Task', resource_label: 'Task', module: 'task', single: over.single, fields: [] };
    TestBed.configureTestingModule({ providers: [
        { provide: BaobabHttpService, useValue: { getDocument: () => over.record ?? of({ id: '1', name: 'TSK-1' }) } },
        { provide: SchemaCacheService, useValue: { getSchema: () => of(schema), getFormRuntime: () => closed(), getAuthoring: () => closed(), getSystemStatus: () => of(null) } },
        { provide: RequestContextService, useValue: { actor: () => 'me', tenantId: () => 'default' } },
        { provide: BaobabMediaService, useValue: { hydrateInitialRecord: (_: unknown, record: unknown) => of(record) } },
        { provide: RecordSharingService, useValue: { access: () => over.access ?? closed() } }
      ] });
    return TestBed.inject(DocumentViewFacade);
  };

  it('carries what the user may do with it', async () => {
    const access = { read: true, write: false, delete: false, share: false, direct: false };
    expect((await firstValueFrom(setup({ access: of(access) }).load('Task', 'TSK-1', null))).access).toEqual(access);
  });

  it('still opens when that is unknown', async () => {
    const vm = await firstValueFrom(setup({}).load('Task', 'TSK-1', null));
    expect(vm.access).toBeNull();
    expect(vm.record?.['name']).toBe('TSK-1');
  });

  it('fails when the record is closed to the user, a single one included', async () => {
    await expect(firstValueFrom(setup({ record: closed() }).load('Task', 'TSK-1', null))).rejects.toThrow();
    TestBed.resetTestingModule();
    await expect(firstValueFrom(setup({ record: closed(), single: true }).load('Task', 'Task', null))).rejects.toThrow();
  });
});
