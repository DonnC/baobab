import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { signal } from '@angular/core';
import { UsageService, OpenedType } from '../../../core/usage/usage.service';
import { FrequentLinksComponent } from './frequent-links.component';

describe('FrequentLinksComponent', () => {
  const mine = signal<OpenedType[]>([]);
  const setup = (types: OpenedType[]) => {
    mine.set(types);
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: UsageService, useValue: { mine, loadMine: () => undefined } }]
    });
    const fixture = TestBed.createComponent(FrequentLinksComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  };
  const type = (name: string, count: number): OpenedType => ({ documentType: name, label: name, count });

  it('stays hidden until two types have been opened', () => {
    expect(setup([type('Task', 9)]).textContent?.trim()).toBe('');
  });

  it('lists at most five, most opened first', () => {
    const element = setup(['Task', 'Timesheet', 'Project', 'Unit', 'Report', 'Workflow'].map((name, i) => type(name, 10 - i)));
    const links = [...element.querySelectorAll('a')].map(link => link.textContent?.trim());
    expect(links).toEqual(['Task', 'Timesheet', 'Project', 'Unit', 'Report']);
    expect(element.textContent).toContain('Frequent');
  });
});
