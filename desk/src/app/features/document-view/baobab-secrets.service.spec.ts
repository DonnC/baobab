import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import type { VfSecretContext } from 'vant-flow';

import { BaobabSecretsService } from './baobab-secrets.service';

describe('BaobabSecretsService', () => {
  let http: HttpTestingController;
  let service: BaobabSecretsService;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(BaobabSecretsService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  const context = (extra: Partial<VfSecretContext> = {}) =>
    ({ fieldname: 'api_key', currentValue: null, ...extra }) as VfSecretContext;

  it('stages the typed value and keeps only the token', async () => {
    const saving = Promise.resolve(service.createSecretHandler('Supplier').save('s3cret', context()));
    const request = http.expectOne('/api/secrets/stage');
    expect(request.request.body).toEqual({ documentType: 'Supplier', field: 'api_key', value: 's3cret' });
    request.flush({ ref: 'bstg:abc' });
    expect(await saving).toEqual({ isSet: true, ref: 'bstg:abc' });
  });

  it('names a table column as table.column', async () => {
    const saving = Promise.resolve(service.createSecretHandler('Supplier')
      .save('s3cret', context({ table: { fieldname: 'endpoints', rowIndex: 2 } })));
    const request = http.expectOne('/api/secrets/stage');
    expect(request.request.body.field).toBe('endpoints.api_key');
    request.flush({ ref: 'bstg:row' });
    await saving;
  });

  it('clears without calling the server', () => {
    expect(service.createSecretHandler('Supplier').clear!(context())).toBeNull();
  });
});
