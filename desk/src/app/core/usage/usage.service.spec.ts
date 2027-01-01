import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { UsageService } from './usage.service';

describe('UsageService', () => {
  let usage: UsageService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    usage = TestBed.inject(UsageService);
    http = TestBed.inject(HttpTestingController);
  });

  it('reports a type once within thirty seconds', () => {
    usage.opened('Sales Order', 1_000);
    http.expectOne(req => req.method === 'POST' && req.url === '/api/usage/opened/Sales%20Order').flush(null);
    usage.opened('Sales Order', 20_000);
    http.expectNone('/api/usage/opened/Sales%20Order');
    usage.opened('Sales Order', 40_000);
    http.expectOne('/api/usage/opened/Sales%20Order').flush(null);
    http.verify();
  });

  it('reads the person\'s most-used types at most once a minute', () => {
    usage.loadMine(100_000);
    http.expectOne('/api/usage/mine').flush([{ documentType: 'Task', label: 'Task', count: 4 }]);
    expect(usage.mine()[0].documentType).toBe('Task');
    usage.loadMine(130_000);
    http.expectNone('/api/usage/mine');
    http.verify();
  });
});
