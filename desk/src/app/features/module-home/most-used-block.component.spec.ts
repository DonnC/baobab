import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { Router, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { VF_PAGE_BLOCK } from 'vant-flow';
import { OpenedType, UsageService } from '../../core/usage/usage.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { MostUsedBlockComponent } from './most-used-block.component';

describe('MostUsedBlockComponent', () => {
  const mine = signal<OpenedType[]>(['Task', 'Unit', 'Timesheet'].map((name, i) => ({ documentType: name, label: name, count: 9 - i })));
  const render = (url: string, limit = '8') => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: UsageService, useValue: { mine, loadMine: () => undefined } },
        { provide: SchemaCacheService, useValue: { getDocumentSummaries: () => of([
          { resource_name: 'Task', module: 'task' }, { resource_name: 'Timesheet', module: 'task' }, { resource_name: 'Unit', module: 'organization' }]) } },
        { provide: VF_PAGE_BLOCK, useValue: { block: signal({ label: 'Most used', settings: { limit } }) } }
      ]
    });
    vi.spyOn(TestBed.inject(Router), 'url', 'get').mockReturnValue(url);
    const fixture = TestBed.createComponent(MostUsedBlockComponent);
    fixture.detectChanges();
    return [...(fixture.nativeElement as HTMLElement).querySelectorAll('a')].map(link => link.textContent?.trim());
  };

  it('shows any type on Desk home, up to the limit', () => {
    expect(render('/desk/dev', '4')).toEqual(['Task', 'Unit', 'Timesheet']);
  });

  it("shows only the app's own types on an app's home", () => {
    expect(render('/desk/module/task')).toEqual(['Task', 'Timesheet']);
  });
});
