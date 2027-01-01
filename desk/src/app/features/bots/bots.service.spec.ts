import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { BotsService, runStateClass } from './bots.service';

describe('BotsService', () => {
  let service: BotsService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(BotsService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads runs about one record by its type and name, newest first', () => {
    let rows: unknown[] = [];
    service.runsFor('Supplier', 'SUP-1').subscribe(value => rows = value);
    const request = http.expectOne(r => r.url === '/api/document/BotRun');
    expect(request.request.params.get('filters')).toBe('[["reference_type","=","Supplier"],["reference_name","=","SUP-1"]]');
    expect(request.request.params.get('order')).toBe('desc');
    request.flush([{ id: 'r1', name: 'BR-1', bot: 'id', state: 'Waiting', reason: 'For approval', started_at: '2027-01-01T10:00:00Z' }]);
    expect(rows).toEqual([{ id: 'BR-1', recordId: 'r1', bot: 'id', state: 'Waiting', reason: 'For approval', startedAt: '2027-01-01T10:00:00Z' }]);
  });

  it('offers the bots that work on a document type and are not off', () => {
    let names: string[] = [];
    service.botsFor('Supplier').subscribe(value => names = value.map(bot => bot.name));
    http.expectOne(r => r.url === '/api/document/Bot').flush([
      { bot_name: 'a', documents: 'Supplier, Invoice', state: 'On' },
      { bot_name: 'b', documents: 'Supplier', state: 'Off' },
      { bot_name: 'c', documents: 'Invoice', state: 'On' }]);
    expect(names).toEqual(['a']);
  });

  it('counts each run\'s files in one read, and asks nothing without runs', () => {
    let counts = new Map<string, number>();
    service.fileCounts(['r1', 'r2']).subscribe(value => counts = value);
    const request = http.expectOne(r => r.url === '/api/document/File');
    expect(request.request.params.get('filters')).toBe('[["attached_to_type","=","BotRun"],["attached_to_id","in",["r1","r2"]]]');
    request.flush([{ attached_to_id: 'r1' }, { attached_to_id: 'r1' }, { attached_to_id: 'r2' }]);
    expect([...counts]).toEqual([['r1', 2], ['r2', 1]]);
    let empty = new Map<string, number>([['x', 1]]);
    service.fileCounts([]).subscribe(value => empty = value);
    expect(empty.size).toBe(0);
  });

  it('starts a bot about a record through the bots API', () => {
    service.start('onboard', 'Supplier', 'SUP-1').subscribe();
    const request = http.expectOne('/api/bots/onboard/runs');
    expect(request.request.body).toEqual({ input: {}, reference_type: 'Supplier', reference_name: 'SUP-1' });
    request.flush({ id: 'BR-1', state: 'Queued' });
  });

  it('colours problem states as warnings', () => {
    expect(runStateClass('Needs checking')).toContain('warning');
    expect(runStateClass('Done')).toContain('brand');
  });
});
