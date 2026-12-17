import type { MockedObject } from "vitest";
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { VfLinkDataSourceRequest } from 'vant-flow';

import { BaobabHttpService, BaobabListResult } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabResourceDefinition } from '../../data-access/models/baobab-api.models';
import { BaobabLinkDataSourceService } from './baobab-link-data-source.service';

const customer: BaobabResourceDefinition = {
  resource_name: 'Customer',
  resource_label: 'Customer',
  module: 'sales',
  table_name: 'tabCustomer',
  tenant_scoped: true,
  autoname: null,
  track_changes: false,
  fields: [
    { field_id: 'code', fieldname: 'code', label: 'Code', fieldtype: 'Data', storage: 'PHYSICAL', required: false, in_list_view: true },
    { field_id: 'customer_name', fieldname: 'customer_name', label: 'Customer Name', fieldtype: 'Data', storage: 'PHYSICAL', required: false, in_list_view: true },
    { field_id: 'credit', fieldname: 'credit', label: 'Credit', fieldtype: 'Float', storage: 'PHYSICAL', required: false, in_list_view: true },
    { field_id: 'notes', fieldname: 'notes', label: 'Notes', fieldtype: 'Data', storage: 'JSONB', required: false }
  ]
};

describe('BaobabLinkDataSourceService', () => {
  let http: MockedObject<BaobabHttpService>;

  beforeEach(() => {
    http = {
      getListResult: vi.fn().mockName("BaobabHttpService.getListResult"),
      getDocument: vi.fn().mockName("BaobabHttpService.getDocument")
    } as unknown as MockedObject<BaobabHttpService>;
    const cache = {
      getSchema: vi.fn().mockName("SchemaCacheService.getSchema")
    };
    cache.getSchema.mockReturnValue(of(customer));
    TestBed.configureTestingModule({
      providers: [{ provide: BaobabHttpService, useValue: http }, { provide: SchemaCacheService, useValue: cache }]
    });
  });

  const request = (query: string) => ({ query, field: { fieldtype: 'Link', options: 'Customer' } }) as unknown as VfLinkDataSourceRequest;

  it('searches the name and every shown text title on the server, in one request', async () => {
    const tafara = { id: 'c-1', name: 'CUST-0001', customer_name: 'Tafara Stores' };
    http.getDocument.mockReturnValue(throwError(() => new Error('not found')));
    http.getListResult.mockReturnValue(of<BaobabListResult>({ rows: [tafara], total: null }));

    const options = await TestBed.inject(BaobabLinkDataSourceService).dataSource(request('tafara')) as Array<{
      id: string;
      title: string;
    }>;

    const searched = vi.mocked(http.getListResult).mock.calls.map(([, list]) => list);
    expect(searched).toEqual([expect.objectContaining({ search: { text: 'tafara', fields: ['name', 'code', 'customer_name'] }, count: false })]);
    expect(options.map(option => option.id)).toEqual(['c-1']);
  });

  it('reads a saved link by its id without searching', async () => {
    const id = '0b6f3f0e-6a7e-4a52-9a3e-1f1f3c1d2e4f';
    http.getDocument.mockReturnValue(of({ id, name: 'CUST-0001', customer_name: 'Tafara Stores' }));
    const options = await TestBed.inject(BaobabLinkDataSourceService).dataSource(request(id)) as Array<{ id: string }>;
    expect(options.map(option => option.id)).toEqual([id]);
    expect(http.getListResult).not.toHaveBeenCalled();
  });
});
