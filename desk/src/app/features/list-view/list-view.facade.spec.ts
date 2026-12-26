import { TestBed } from '@angular/core/testing';
import { firstValueFrom, of } from 'rxjs';
import { ListViewFacade } from './list-view.facade';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';

describe('Polymorphic reference lists', () => {
  it('shows configured columns without loading a fictitious target or fetching records per row', async () => {
    const fields = [{ fieldname: 'action', label: 'Action', fieldtype: 'data', in_list_view: true }, { fieldname: 'reference_id', label: 'Record', fieldtype: 'Link', options: 'field:reference_type', in_list_view: false }];
    const cache = { getSchema: vi.fn().mockReturnValue(of({ resource_name: 'AuditEvent', fields })),
      getFieldTypes: vi.fn().mockReturnValue(of(Object.fromEntries(fields.map(field => [field.fieldname, { fieldtype: field.fieldtype, options: field.options }])))), getDocument: vi.fn() };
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

describe('List pages', () => {
  it('ask only for the shown columns and title only the shown links', async () => {
    const fields = [
      { fieldname: 'subject', label: 'Subject', fieldtype: 'data', storage: 'physical', in_list_view: true },
      { fieldname: 'project', label: 'Project', fieldtype: 'Link', options: 'Project', storage: 'physical', in_list_view: true },
      { fieldname: 'owner_team', label: 'Team', fieldtype: 'Link', options: 'Team', storage: 'physical', in_list_view: false },
      { fieldname: 'notes', label: 'Notes', fieldtype: 'text', storage: 'json', in_list_view: false }
    ];
    const rows = [{ name: 'T-1', subject: 'A', project: 'p-1', owner_team: 't-1' }];
    const http = { getListResult: vi.fn().mockReturnValue(of({ rows, total: 1 })) };
    const cache = { getSchema: vi.fn().mockReturnValue(of({ resource_name: 'Task', fields })),
      getFieldTypes: vi.fn().mockReturnValue(of(null)), getTitles: vi.fn().mockReturnValue(of({ 'p-1': 'Office refit' })) };
    TestBed.configureTestingModule({ providers: [ListViewFacade, { provide: SchemaCacheService, useValue: cache },
      { provide: BaobabHttpService, useValue: http }] });
    const facade = TestBed.inject(ListViewFacade);

    const result = await firstValueFrom(facade.load('Task', 0, 20));
    expect(http.getListResult.mock.calls[0][1].fields).toEqual(['name', 'id', 'version', 'modified_at', 'subject', 'project']);
    expect(cache.getTitles).toHaveBeenCalledTimes(1);
    expect(cache.getTitles).toHaveBeenCalledWith('Project', ['p-1']);
    expect(result.rows[0]['__display']).toEqual({ project: 'Office refit' });

    await firstValueFrom(facade.load('Task', 0, 20, [], null, '', ['name', 'notes']));
    expect(http.getListResult.mock.calls[1][1].fields).toBeUndefined();
  });

  it('count once per filter, keep it while paging, and say when more match than were counted', async () => {
    const fields = [{ fieldname: 'subject', label: 'Subject', fieldtype: 'data', storage: 'physical', in_list_view: true }];
    const rows = Array.from({ length: 20 }, (_, index) => ({ name: `T-${index}`, subject: 'A' }));
    const http = { getListResult: vi.fn().mockReturnValue(of({ rows, total: null, atLeast: 1000 })) };
    const cache = { getSchema: vi.fn().mockReturnValue(of({ resource_name: 'Task', fields })),
      getFieldTypes: vi.fn().mockReturnValue(of(null)), getTitles: vi.fn().mockReturnValue(of({})) };
    TestBed.configureTestingModule({ providers: [ListViewFacade, { provide: SchemaCacheService, useValue: cache },
      { provide: BaobabHttpService, useValue: http }] });
    const facade = TestBed.inject(ListViewFacade);

    const first = await firstValueFrom(facade.load('Task', 0, 20));
    expect(first.atLeast).toBe(1000);
    expect(first.hasNextPage).toBe(true);
    expect(http.getListResult.mock.calls[0][1].count).toBeUndefined();

    const second = await firstValueFrom(facade.load('Task', 1, 20));
    expect(http.getListResult.mock.calls[1][1].count).toBe(false);
    expect(second.atLeast).toBe(1000);

    await firstValueFrom(facade.load('Task', 1, 20, [{ field: 'subject', op: '=', value: 'B' }]));
    expect(http.getListResult.mock.calls[2][1].count).toBeUndefined();
  });
});
