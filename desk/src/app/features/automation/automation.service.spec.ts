import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { AutomationService } from './automation.service';

describe('AutomationService', () => {
  let service: AutomationService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(AutomationService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  const run = { name: 'run-1', workflow: 'supplier-onboarding', version: '1', state: 'PAUSED', control: 'PAUSE', node: 'create',
    history: '[{"type":"PAUSED"}]', definition: '{"name":"supplier-onboarding","version":"1","nodes":{}}', instance_key: 'REQ-1007' };

  it('reads runs about a record as AutomationRun documents', () => {
    let rows: unknown[] = [];
    service.forDocument('Supplier', 'SUP-0042').subscribe(value => rows = value);
    const request = http.expectOne(r => r.url === '/api/document/AutomationRun');
    expect(request.request.params.get('reference_type')).toBe('Supplier');
    expect(request.request.params.get('reference_id')).toBe('SUP-0042');
    expect(request.request.params.get('limit')).toBe('20');
    request.flush([run]);
    expect(rows).toEqual([expect.objectContaining({ id: 'run-1', state: 'PAUSED', instanceKey: 'REQ-1007' })]);
  });

  it('sends control as one command and reads the run again', () => {
    let state = '';
    service.action('run-1', 'control/PAUSE').subscribe(value => state = value.state);
    const command = http.expectOne('/api/automation/runs/run-1/commands');
    expect(command.request.body).toEqual(expect.objectContaining({ command: 'pause' }));
    expect(command.request.headers.get('X-Baobab-Automation-Protocol')).toBe('experimental-1');
    command.flush({});
    const read = http.expectOne('/api/document/AutomationRun/run-1');
    read.flush(run);
    expect(state).toBe('PAUSED');
  });

  it('names a delivery retry by its delivery', () => {
    service.action('run-1', 'deliveries/d-7/retry', { evidence: 'checked' }).subscribe();
    const command = http.expectOne('/api/automation/runs/run-1/commands');
    expect(command.request.body).toEqual(expect.objectContaining({ command: 'retry-delivery', delivery: 'd-7', evidence: 'checked' }));
    command.flush({});
    http.expectOne('/api/document/AutomationRun/run-1').flush(run);
  });

  it('parses a run document into history and definition', () => {
    let history: unknown[] = [];
    service.read('run-1').subscribe(value => history = value.history);
    http.expectOne('/api/document/AutomationRun/run-1').flush(run);
    expect(history).toEqual([{ type: 'PAUSED' }]);
  });
});
