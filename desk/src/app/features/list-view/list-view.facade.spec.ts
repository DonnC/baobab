import { TestBed } from '@angular/core/testing';
import { firstValueFrom, of } from 'rxjs';
import { ListViewFacade } from './list-view.facade';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';

describe('Polymorphic reference lists', () => {
  it('shows configured columns without loading a fictitious target or fetching records per row', async () => {
    const fields = [{ fieldname: 'action', label: 'Action', fieldtype: 'data', in_list_view: true }, { fieldname: 'reference_id', label: 'Record', fieldtype: 'Link', options: 'field:reference_type', in_list_view: false }];
    const cache = { getSchema: vi.fn().mockReturnValue(of({ resource_name: 'AuditEvent', fields })),
      getAuthoring: vi.fn().mockReturnValue(of({ extracted_schema: { fields } })), getDocument: vi.fn() };
    const rows = [{ name: 'event-1', action: 'document.updated', reference_type: 'Project', reference_id: 'record-id' }];
    TestBed.configureTestingModule({ providers: [ListViewFacade, { provide: SchemaCacheService, useValue: cache },
        { provide: BaobabHttpService, useValue: { getListResult: () => of({ rows, total: 1 }) } }] });
    const result = await firstValueFrom(TestBed.inject(ListViewFacade).load('AuditEvent', 0, 20));
    expect(result.columns.some(column => column.key === 'action')).toBe(true);
    expect(result.rows).toEqual(rows);
    expect(cache.getSchema).toHaveBeenCalledTimes(1);
    expect(cache.getSchema).toHaveBeenCalledWith('AuditEvent', true);
    expect(cache.getDocument).not.toHaveBeenCalled();
  });
});
