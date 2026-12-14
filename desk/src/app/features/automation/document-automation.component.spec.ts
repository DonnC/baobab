import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { DocumentAutomationComponent } from './document-automation.component';
import { AutomationService } from './automation.service';

describe('Bot runs beside a document', () => {
  const run = { id: 'run-1', workflow: 'invoice-bot', version: '1', state: 'RUNNING', control: 'RUN', node: 'post', reason: null,
    createdAt: '2026-12-01T10:00:00Z', updatedAt: '2026-12-01T10:05:00Z', revision: 3, pendingDeliveries: 0 };

  function setup(operate: boolean, runs = [run]) {
    const api = {
      access: signal({ enabled: true, read: true, operate }),
      forDocument: jasmine.createSpy().and.returnValue(of(runs)),
      bots: jasmine.createSpy().and.returnValue(of([{ name: 'invoice-bot', version: '2', title: 'Post invoice', documents: ['Invoice'], runtime: 'in_app', app: 'finance', steps: 2, triggers: 0 }])),
      startFor: jasmine.createSpy().and.returnValue(of({ id: 'run-2' })),
      action: jasmine.createSpy().and.returnValue(of({ ...run, state: 'PAUSED' }))
    };
    TestBed.configureTestingModule({ imports: [DocumentAutomationComponent],
      providers: [provideRouter([]), { provide: AutomationService, useValue: api }] });
    const fixture = TestBed.createComponent(DocumentAutomationComponent);
    fixture.componentRef.setInput('documentType', 'Invoice');
    fixture.componentRef.setInput('documentName', 'INV-001');
    fixture.detectChanges();
    return { fixture, api };
  }

  it('lists the runs about this record', () => {
    const { fixture, api } = setup(false);
    expect(api.forDocument).toHaveBeenCalledWith('Invoice', 'INV-001');
    expect(fixture.nativeElement.textContent).toContain('invoice-bot');
    expect(fixture.nativeElement.textContent).toContain('RUNNING');
  });

  it('lets an operator pause a run and shows the new state', () => {
    const { fixture, api } = setup(true);
    (fixture.nativeElement.querySelector('[aria-label="Pause run"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(api.action).toHaveBeenCalledWith('run-1', 'control/PAUSE');
    expect(fixture.nativeElement.textContent).toContain('PAUSED');
  });

  it('never offers controls to a viewer, or for finished runs', () => {
    expect(setup(false).fixture.nativeElement.querySelector('[aria-label="Stop run"]')).toBeNull();
    TestBed.resetTestingModule();
    expect(setup(true, [{ ...run, state: 'COMPLETED' }]).fixture.nativeElement.querySelector('[aria-label="Stop run"]')).toBeNull();
  });

  it('offers the bots that work on this document type and starts one about the record', () => {
    const { fixture, api } = setup(true);
    expect(api.bots).toHaveBeenCalledWith('', 'Invoice');
    const run = [...fixture.nativeElement.querySelectorAll('button')].find((b: any) => b.textContent.includes('Post invoice')) as HTMLButtonElement;
    run.click();
    expect(api.startFor).toHaveBeenCalledWith('invoice-bot', 'Invoice', 'INV-001');
    expect(api.forDocument).toHaveBeenCalledTimes(2);
  });

  it('says so when no bot has worked on the record', () => {
    expect(setup(true, []).fixture.nativeElement.textContent).toContain('No bot has worked on this record.');
  });
});
