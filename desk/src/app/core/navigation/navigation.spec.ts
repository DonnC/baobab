import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, ViewTransitionInfo } from '@angular/router';
import { firstValueFrom, of } from 'rxjs';

import { pageTransition } from './page-transition';
import { IdlePreloading } from './preloading';

const page = (...parts: string[]): ActivatedRouteSnapshot =>
  ({ url: parts.slice(0, 1), firstChild: parts.length > 1 ? page(...parts.slice(1)) : null }) as unknown as ActivatedRouteSnapshot;

describe('Page transition', () => {
  const skipped = (from: ActivatedRouteSnapshot, to: ActivatedRouteSnapshot, reduce = false): boolean => {
    vi.stubGlobal('matchMedia', () => ({ matches: reduce }));
    const skipTransition = vi.fn();
    pageTransition({ transition: { skipTransition }, from, to } as unknown as ViewTransitionInfo);
    return skipTransition.mock.calls.length > 0;
  };
  afterEach(() => vi.unstubAllGlobals());

  it('fades between pages only, and never with reduced motion', () => {
    expect(skipped(page('desk', 'app', 'Task'), page('desk', 'app', 'Project'))).toBe(false);
    expect(skipped(page('desk', 'app', 'Task'), page('desk', 'app', 'Task'))).toBe(true);
    expect(skipped(page('desk', 'dev'), page('desk', 'shared'), true)).toBe(true);
  });
});

describe('Idle preloading', () => {
  it.each([['/desk/dev', true, true], ['/desk/dev', undefined, false], ['/shop', true, false]])('at %s, marked %s: %s', async (url, preload, fetched) => {
    vi.spyOn(TestBed.inject(Router), 'url', 'get').mockReturnValue(url);
    const load = vi.fn(() => of('code'));
    await firstValueFrom(TestBed.inject(IdlePreloading).preload({ data: { preload } }, load), { defaultValue: null });
    expect(load.mock.calls.length > 0).toBe(fetched);
  });
});
