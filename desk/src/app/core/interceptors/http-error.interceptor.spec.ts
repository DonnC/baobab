import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { isRecordConflict } from '../errors/record-conflict';
import { httpErrorInterceptor } from './http-error.interceptor';

describe('saving a record someone else changed', () => {
  let http: HttpTestingController;
  let service: BaobabHttpService;
  let overlay: OverlayManagerService;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([httpErrorInterceptor])), provideHttpClientTesting()]
    });
    http = TestBed.inject(HttpTestingController);
    service = TestBed.inject(BaobabHttpService);
    overlay = TestBed.inject(OverlayManagerService);
  });

  afterEach(() => http.verify());

  const save = (status: number, code: string): unknown => {
    let failure: unknown;
    service.saveDocument('Task', 'TSK-1', { title: 'Mine', version: 3 }).subscribe({ error: error => (failure = error) });
    const request = http.expectOne(req => req.method === 'PUT');
    expect(request.request.body.version).toBe(3);
    request.flush({ detail: 'Refused', code }, { status, statusText: 'Refused' });
    return failure;
  };

  it('leaves a conflict to the form, which offers the latest version', () => {
    expect(isRecordConflict(save(409, 'BB-32'))).toBe(true);
    expect(overlay.toasts()).toEqual([]);
  });

  it('still reports other refusals', () => {
    expect(isRecordConflict(save(409, 'BB-34'))).toBe(false);
    expect(overlay.toasts()[0]?.message).toBe('Refused');
  });

  it('shows the reference of an error people cannot fix, once', () => {
    const reference = '7K4M2Q';
    service.updateDocument('Task', 'TSK-1', {}).subscribe({ error: () => undefined });
    http.expectOne(req => req.method === 'PUT').flush({ detail: `It failed. (BB-90, ${reference})`, code: 'BB-90', reference },
      { status: 500, statusText: 'Failed' });
    service.updateDocument('Task', 'TSK-1', {}).subscribe({ error: () => undefined });
    http.expectOne(req => req.method === 'PUT').flush({ detail: 'Subject is required', code: 'BB-30', reference }, { status: 400, statusText: 'Refused' });
    expect(overlay.toasts().map(toast => [toast.message, toast.code, toast.reference]))
      .toEqual([['It failed.', 'BB-90', reference], ['Subject is required', 'BB-30', undefined]]);
  });

  it('reports a conflict when the caller does not handle it', () => {
    service.updateDocument('Task', 'TSK-1', { version: 3 }).subscribe({ error: () => undefined });
    http.expectOne(req => req.method === 'PUT')
      .flush({ detail: 'Changed', code: 'BB-32' }, { status: 409, statusText: 'Conflict' });
    expect(overlay.toasts()[0]?.message).toBe('Changed');
  });
});
