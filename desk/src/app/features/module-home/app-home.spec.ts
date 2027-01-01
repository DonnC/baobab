import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Subject } from 'rxjs';
import { VfPage, VfPageBlock, VfPageBuilder, provideVfFlow } from 'vant-flow';
import { By } from '@angular/platform-browser';

import { DOCUMENTS_CHANGED_CATEGORY, RealtimeService } from '../../core/realtime/realtime.service';
import { decodeFilters, describeFilter } from '../../utils/helpers/list-filter.helper';
import { HOME_BLOCKS, fieldNote } from './app-home-blocks';
import { AppHomeComponent } from './app-home.component';
import { AppHome, AppHomeService, recordsTarget } from './app-home.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { of } from 'rxjs';
import { BaobabSystemStatus } from '../../data-access/models/baobab-api.models';

const URL = '/api/system/apps/task/home';
const open: VfPageBlock = { id: 'open', fieldname: 'open', type: 'Number', label: 'Open', settings: { document: 'Task',
  filters: [{ field: 'assigned_to', op: '=', value: '@me' }, { field: 'status', op: 'in', value: 'Open, Blocked' }, ['subject', 'like', '%pay%']] } };

@Component({ imports: [AppHomeComponent], template: `{{ home.ready() ? 'Customize' : 'Wait' }}<app-home-page #home appId="task" />` })
class Header {}

describe('App Home', () => {
  let http: HttpTestingController;
  const events = new Subject<any>();
  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      provideVfFlow({ pageBlocks: HOME_BLOCKS }), { provide: RealtimeService, useValue: { documentEvents$: events } }] });
    http = TestBed.inject(HttpTestingController);
    // Every document type is readable unless a test says otherwise.
    vi.spyOn(TestBed.inject(SchemaCacheService), 'getSystemStatus').mockReturnValue(of({ loaded_document_types: [] } as unknown as BaobabSystemStatus));
  });

  it('leaves out blocks about documents the person may not read', async () => {
    vi.spyOn(TestBed.inject(SchemaCacheService), 'getSystemStatus').mockReturnValue(of({ loaded_document_types: ['Task'] } as unknown as BaobabSystemStatus));
    const hidden: string[] = [];
    const frm = { set_df_property: (field: string) => hidden.push(field) };
    const blocks: VfPageBlock[] = [{ id: 'tasks', fieldname: 'tasks', type: 'Shortcut', settings: { document: 'Task' } },
      { id: 'versions', fieldname: 'versions', type: 'Shortcut', settings: { document: 'Version' } },
      { id: 'errors', fieldname: 'errors', type: 'Number', settings: { document: 'Task' } }];
    const answer = TestBed.inject(AppHomeService).dataSource({ blocks, frm } as never);
    await new Promise(done => setTimeout(done));
    http.expectOne('/api/system/apps/home/data').flush({ errors: { error: 'You do not have access to Task.', denied: true } });
    expect(Object.keys(await answer)).toEqual(['tasks']);
    expect(hidden).toEqual(['versions', 'errors']);
  });

  it('an address shortcut that names a document opens the address, for people who may read the document', async () => {
    vi.spyOn(TestBed.inject(SchemaCacheService), 'getSystemStatus').mockReturnValue(of({ loaded_document_types: ['InstalledApp'] } as unknown as BaobabSystemStatus));
    const block: VfPageBlock = { id: 'build', fieldname: 'build', type: 'Shortcut', settings: { open: 'address', target: '/desk/build', document: 'InstalledApp' } };
    expect(await TestBed.inject(AppHomeService).dataSource({ blocks: [block], frm: { set_df_property: () => undefined } } as never))
      .toEqual({ build: { value: { target: '/desk/build' } } });
  });

  async function show(home: Partial<AppHome>) {
    const fixture = TestBed.createComponent(AppHomeComponent);
    fixture.componentRef.setInput('appId', 'task');
    fixture.detectChanges();
    http.expectOne(URL).flush({ app_id: 'task', level: 'APP', outdated: false, can_design: false, can_ship: false,
      page: { name: 'task-home', blocks: [open] }, ...home });
    const settle = async () => { await new Promise(done => setTimeout(done)); fixture.detectChanges(); await new Promise(done => setTimeout(done)); fixture.detectChanges(); };
    await settle();
    return { fixture, settle, text: () => (fixture.nativeElement as HTMLElement).textContent ?? '' };
  }

  it('names a field by its label with its stored name beneath, so a saved block can be matched', () => {
    expect(fieldNote('workflow_state')).toBe('workflow_state · set by the approval workflow');
    expect(fieldNote('log_date')).toBe('log_date');
  });

  it('a number opens exactly the records it counts', () => {
    const filters = decodeFilters(new URLSearchParams(recordsTarget(open).split('?')[1]).get('filters'));
    expect(recordsTarget(open)).toMatch(/^\/desk\/app\/Task\?filters=/);
    expect(filters).toEqual([{ field: 'assigned_to', op: '=', value: '@me' }, { field: 'status', op: 'in', value: ['Open', 'Blocked'] }, { field: 'subject', op: 'like', value: 'pay' }]);
    expect(describeFilter({ field: 'due', op: '<', value: '@today-7' }, undefined)).toBe('due < today - 7 days');
  });

  it('a shortcut asks the server only when it shows a count', async () => {
    const shortcut = (fieldname: string, settings: object): VfPageBlock => ({ id: fieldname, fieldname, type: 'Shortcut', label: fieldname, settings });
    const answer = TestBed.inject(AppHomeService).dataSource({ blocks: [shortcut('add', { document: 'Task', open: 'new', count: '{} open' }),
      shortcut('all', { document: 'Task' }), shortcut('late', { document: 'Task', count: '{} late' })] } as never);
    await new Promise(done => setTimeout(done));
    const request = http.expectOne('/api/system/apps/home/data');
    expect(request.request.body.blocks.map((block: VfPageBlock) => block.fieldname)).toEqual(['late']);
    request.flush({ late: { value: 3 } });
    expect(await answer).toEqual({ add: { value: { target: '/desk/app/Task/new' } }, all: { value: { target: '/desk/app/Task' } },
      late: { value: { value: 3, target: '/desk/app/Task' } } });
  });

  it('a shortcut opens a web page by its route and a portal where the server has it', async () => {
    const shortcut = (fieldname: string, page: string): VfPageBlock => ({ id: fieldname, fieldname, type: 'Shortcut', settings: { open: 'page', page } });
    const answer = TestBed.inject(AppHomeService).dataSource({ blocks: [shortcut('summary', '/task/summary'), shortcut('portal', 'task/operations'), shortcut('gone', 'old/portal')] } as never);
    await new Promise(done => setTimeout(done));
    http.expectOne('/api/system/apps/task/pages').flush({ web_pages: [], portals: [{ id: 'operations', title: 'Operations', url: 'http://localhost:8080/task-portal/' }] });
    http.expectOne('/api/system/apps/old/pages').flush({}, { status: 403, statusText: 'Forbidden' });
    expect(await answer).toEqual({ summary: { value: { target: '/task/summary' } }, portal: { value: { target: 'http://localhost:8080/task-portal/' } }, gone: { error: 'Not available.' } });
  });

  it('answers the header around it before and after it loads', async () => {
    const fixture = TestBed.createComponent(Header);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Wait');
    http.expectOne(URL).flush({ level: null, page: null });
    await new Promise(done => setTimeout(done)); fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Customize');
  });

  it('asks once for its blocks and again for those whose document changed', async () => {
    const { fixture, settle, text } = await show({});
    http.expectOne('/api/system/apps/home/data').flush({ open: { value: 4 } });
    await settle();
    expect(text()).toContain('4');
    const changed = vi.spyOn(fixture.debugElement.query(By.directive(VfPage)).componentInstance as VfPage, 'changed');
    events.next({ category: 'document.version.recorded', documentType: 'Task' });
    events.next({ category: DOCUMENTS_CHANGED_CATEGORY, documentType: 'Task' });
    expect(changed).toHaveBeenCalledTimes(1);
    expect(changed.mock.calls[0][0](open)).toBe(true);
    expect(changed.mock.calls[0][0]({ ...open, settings: { document: 'Project' } })).toBe(false);
  });

  it('offers HTML and saving for everyone only to people who may design the app', async () => {
    const { fixture, settle } = await show({ can_design: true, can_ship: true });
    fixture.componentInstance.customize(); await settle();
    const builder = () => fixture.debugElement.query(By.directive(VfPageBuilder)).componentInstance as VfPageBuilder;
    expect(builder().allowCode()).toBe(true);
    const select: HTMLSelectElement = fixture.nativeElement.querySelector('[aria-label="Save for"]');
    expect([...select.options].map(option => option.value)).toEqual(['USER', 'SITE', 'APP']);
    select.value = 'SITE'; select.dispatchEvent(new Event('change'));
    [...fixture.nativeElement.querySelectorAll('button')].find((button: HTMLElement) => button.textContent?.trim() === 'Save').click();
    const saved = http.expectOne(request => request.method === 'PUT');
    expect(saved.request.params.get('level')).toBe('SITE');
    expect(saved.request.body.blocks[0].fieldname).toBe('open');
  });

  it('stays away while the documents are shown', async () => {
    const { fixture, settle } = await show({});
    http.expectOne('/api/system/apps/home/data').flush({ open: { value: 4 } });
    fixture.componentRef.setInput('shown', false); await settle();
    expect(fixture.debugElement.query(By.directive(VfPage))).toBeNull();
    expect(fixture.componentInstance.filled()).toBe(true);
  });

  it('tells a person with a copy that a newer page is available', async () => {
    const { text, fixture, settle } = await show({ level: 'USER', outdated: true });
    expect(text()).toContain('A newer version');
    fixture.componentInstance.customize(); await settle();
    expect(fixture.nativeElement.querySelector('[aria-label="Save for"]')).toBeNull();
  });

  it('adds a block from a list to the person\'s own copy', async () => {
    const added = TestBed.inject(AppHomeService).add('task', { type: 'Number', label: 'Mine', settings: { document: 'Task' } });
    http.expectOne(URL).flush({ page: { name: 'task-home', title: 'Task', blocks: [{ ...open, fieldname: 'added' }] } });
    await new Promise(done => setTimeout(done));
    const saved = http.expectOne(request => request.method === 'PUT' && request.params.get('level') === 'USER');
    expect(saved.request.body.blocks.map((block: VfPageBlock) => block.fieldname)).toEqual(['added', 'added_2']);
    saved.flush({});
    await added;
  });
});
