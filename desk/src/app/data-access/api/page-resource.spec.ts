import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { pageResource } from './page-resource';

describe('pageResource', () => {
  const settled = async () => { await new Promise(resolve => setTimeout(resolve)); TestBed.tick(); };

  function open(keep: boolean) {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const page = signal<number | null>(null);
    const data = TestBed.runInInjectionContext(() => pageResource<string[]>(
      () => page() === null ? undefined : { url: '/rows', params: { page: page()! } },
      { keep, failure: ({ status }) => `Failed with ${status}` }));
    TestBed.tick();
    return { page, data, http: TestBed.inject(HttpTestingController) };
  }

  it('reads nothing without a request, then follows it', async () => {
    const { page, data, http } = open(false);
    http.expectNone(() => true);
    page.set(1);
    TestBed.tick();
    expect(data.busy()).toBe(true);
    http.expectOne('/rows?page=1').flush(['a'], { headers: { 'X-Total-Count': '7' } });
    await settled();
    expect([data.value(), data.total(), data.busy(), data.error()]).toEqual([['a'], 7, false, '']);
    expect(data.updated()).toBeInstanceOf(Date);
  });

  it('cancels an answer nobody waits for any more', async () => {
    const { page, data, http } = open(false);
    page.set(1);
    TestBed.tick();
    const first = http.expectOne('/rows?page=1');
    page.set(2);
    TestBed.tick();
    expect(first.cancelled).toBe(true);
    http.expectOne('/rows?page=2').flush(['b']);
    await settled();
    expect(data.value()).toEqual(['b']);
    expect(data.total()).toBeNull();
  });

  it('keeps the last answer while the next one loads only when asked to', async () => {
    for (const keep of [true, false]) {
      TestBed.resetTestingModule();
      const { page, data, http } = open(keep);
      page.set(1);
      TestBed.tick();
      http.expectOne('/rows?page=1').flush(['a']);
      await settled();
      expect(data.value()).toEqual(['a']);
      page.set(2);
      TestBed.tick();
      expect(data.value()).toEqual(keep ? ['a'] : null);
      http.expectOne('/rows?page=2').flush({}, { status: 403, statusText: 'Forbidden' });
      await settled();
      expect([data.value(), data.error(), data.updated()]).toEqual([null, 'Failed with 403', null]);
    }
  });

  it('reads the same thing again on reload and shows the earlier answer meanwhile', async () => {
    const { page, data, http } = open(false);
    page.set(1);
    TestBed.tick();
    http.expectOne('/rows?page=1').flush(['a']);
    await settled();
    data.reload();
    TestBed.tick();
    expect(data.value()).toEqual(['a']);
    http.expectOne('/rows?page=1').flush(['b']);
    await settled();
    expect(data.value()).toEqual(['b']);
  });
});
