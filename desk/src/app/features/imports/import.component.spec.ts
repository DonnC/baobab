import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { NEVER, of } from 'rxjs';
import { RealtimeService } from '../../core/realtime/realtime.service';
import { BbOverlay } from '@baobab/ui-angular';
import { ImportComponent } from './import.component';

describe('Data import', () => {
  function setup() {
    const overlay = { showError: vi.fn().mockName('showError') };
    TestBed.configureTestingModule({ imports: [ImportComponent], providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]), { provide: BbOverlay, useValue: overlay }, { provide: RealtimeService, useValue: { documentEvents$: NEVER } },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ documentType: 'Task' }) }, queryParamMap: of(convertToParamMap({})) } }] });
    const fixture = TestBed.createComponent(ImportComponent), http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/imports/fields?document=Task&mode=Insert').flush([{ fieldname: 'subject', label: 'Subject', required: true, fieldtype: 'data' }]);
    http.expectOne('/api/imports?document=Task').flush([]);
    fixture.detectChanges();
    return { fixture, http, overlay };
  }
  it('requires a file and presents a main-record template', async () => {
    const { fixture, http } = setup();
    await fixture.componentInstance.upload();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Choose a CSV or XLSX file.');
    expect(fixture.nativeElement.textContent).toContain('Download template');
    http.verify();
    fixture.destroy();
  });
  it('requires another check when a ready mapping or clear-empty setting changes', () => {
    const { fixture, http } = setup(), component = fixture.componentInstance;
    component.run.set({ id: 'run-1', document_type: 'Task', mode: 'Update', state: 'Ready', file_name: 'tasks.csv', total: 2, headers: ['Subject'], mapping: { Subject: 'subject' }, clear: [], counts: [] });
    component.mapping.set({ Subject: 'subject' });
    fixture.detectChanges();
    const start = () => [...fixture.nativeElement.querySelectorAll('button')].find((b: any) => b.textContent.trim() === 'Start checked import') as HTMLButtonElement;
    expect(start().disabled).toBe(false);
    component.mapping.set({ Subject: '' });
    fixture.changeDetectorRef.markForCheck();
    fixture.detectChanges();
    expect(start().disabled).toBe(true);
    component.mapping.set({ Subject: 'subject' });
    component.clear.set(['subject']);
    fixture.changeDetectorRef.markForCheck();
    fixture.detectChanges();
    expect(start().disabled).toBe(true);
    http.verify();
    fixture.destroy();
  });
  it('sends the reviewed mapping to background preflight', async () => {
    const { fixture, http } = setup(), component = fixture.componentInstance;
    component.run.set({ id: 'run-1', document_type: 'Task', mode: 'Insert', state: 'Draft', file_name: 'tasks.csv', total: 1, headers: ['Subject'], mapping: { Subject: 'subject' }, clear: [], counts: [] });
    component.mapping.set({ Subject: 'subject' });
    const pending = component.command('check');
    const request = http.expectOne('/api/imports/run-1/check');
    expect(request.request.body).toEqual({ mapping: { Subject: 'subject' }, clear: [] });
    request.flush({ ...component.run(), state: 'Checking' });
    await Promise.resolve();
    http.expectOne('/api/imports/run-1/rows?offset=0&limit=3').flush([]);
    await Promise.resolve();
    await Promise.resolve();
    http.expectOne('/api/imports?document=Task').flush([]);
    await pending;
    expect(component.run()?.state).toBe('Checking');
    http.verify();
    fixture.destroy();
  });
  it('accepts a dropped file without parsing its data in the browser', () => {
    const { fixture, http } = setup();
    const files = [new File(['subject\nFirst\nSecond\nThird'], 'tasks.csv', { type: 'text/csv' })];
    const event = Object.assign(new Event('drop', { cancelable: true }), { dataTransfer: { files } }) as unknown as DragEvent;
    fixture.componentInstance.dropFile(event);
    fixture.detectChanges();
    expect(event.defaultPrevented).toBe(true);
    expect(fixture.nativeElement.textContent).toContain('tasks.csv');
    expect(fixture.nativeElement.textContent).not.toContain('CSV delimiter');
    expect(fixture.nativeElement.textContent).not.toContain('Excel worksheet');
    http.verify();
    fixture.destroy();
  });
  it('shows an error popup once and highlights the download action', () => {
    const { fixture, http, overlay } = setup();
    const failed = { id: 'run-error', document_type: 'Task', mode: 'Insert', state: 'Draft', file_name: 'tasks.csv', total: 3, headers: ['subject'], mapping: { subject: 'subject' }, clear: [], counts: [{ state: 'Invalid', count: 1 }], error_message: 'Correct one row' };
    fixture.componentInstance.run.set(failed);
    fixture.detectChanges();
    expect(overlay.showError).toHaveBeenCalledTimes(1);
    expect(overlay.showError).toHaveBeenCalledWith('Import needs attention', 'Correct one row');
    expect(fixture.nativeElement.querySelector('[aria-label="Download errors — attention required"]').classList.contains('ring-2')).toBe(true);
    fixture.componentInstance.run.set({ ...failed });
    fixture.detectChanges();
    expect(vi.mocked(overlay.showError).mock.calls.length).toBe(1);
    http.verify();
    fixture.destroy();
  });
  it('requests only the first three records for the file preview', async () => {
    const { fixture, http } = setup();
    fixture.componentInstance.run.set({ id: 'preview', document_type: 'Task', mode: 'Insert', state: 'Draft', file_name: 'tasks.csv', total: 5000, headers: ['subject'], mapping: { subject: 'subject' }, clear: [], counts: [] });
    const loading = fixture.componentInstance.loadRows();
    http.expectOne('/api/imports/preview/rows?offset=0&limit=3').flush([1, 2, 3].map(number => ({ row_number: number + 1, state: 'Unchecked', cells: ['Task ' + number] })));
    await loading;
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('First 3 of 5000 records');
    http.verify();
    fixture.destroy();
  });

});
