import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { provideRouter } from '@angular/router';
import { of, Subject } from 'rxjs';
import { ActivityPanelComponent } from './activity-panel.component';
import { AuditService } from '../../audit/audit.service';
import { AutomationService } from '../../automation/automation.service';
import { RequestContextService } from '../../../core/auth/request-context.service';
import { RealtimeService } from '../../../core/realtime/realtime.service';
import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { OverlayManagerService } from '../../../shared/ui/dialog/overlay-manager.service';
import { RealtimeMessage } from '../../../data-access/models/baobab-api.models';

describe('Document field change activity', () => {
  function version(index: number) { return { name: 'version-' + index, ref_type: 'Task', ref_id: 'task-id', changed_by: 'editor', created_at: `2026-12-07T07:00:${String(index).padStart(2, '0')}Z`, changes: { subject: { old: 'Before text', new: 'After ' + index } } }; }
  function setup(count = 1) {
    const events = new Subject<RealtimeMessage>();
    const audit = { replay: () => of(false), forDocument: vi.fn(), versions: vi.fn().mockReturnValue(of(Array.from({ length: count }, (_, index) => version(index)))), version: vi.fn().mockReturnValue(of(version(50))) };
    TestBed.configureTestingModule({ imports: [ActivityPanelComponent], providers: [provideRouter([]),
        { provide: AuditService, useValue: audit }, { provide: RealtimeService, useValue: { documentEvents$: events } },
        { provide: AutomationService, useValue: { access: signal({ enabled: false, read: false, operate: false }) } },
        { provide: RequestContextService, useValue: { actor: () => 'reviewer' } }, { provide: BaobabHttpService, useValue: {} },
        { provide: OverlayManagerService, useValue: { showError: vi.fn(), showSuccess: vi.fn() } }
      ] });
    const fixture = TestBed.createComponent(ActivityPanelComponent);
    fixture.componentRef.setInput('documentType', 'Task');
    fixture.componentRef.setInput('documentId', 'task-id');
    fixture.detectChanges();
    return { fixture, audit, events };
  }
  it('shows only field changes, capped at twenty, with a scoped Version continuation', () => {
    const { fixture, audit } = setup(21);
    expect(audit.forDocument).not.toHaveBeenCalled();
    expect(fixture.nativeElement.querySelectorAll('article').length).toBe(20);
    expect(fixture.nativeElement.textContent).toContain('Before text');
    const link = fixture.nativeElement.querySelector('a');
    expect(link.textContent).toContain('View more field changes');
    const url = new URL(link.href);
    expect(url.pathname).toBe('/desk/app/Version');
    expect(JSON.parse(url.searchParams.get('filters')!)).toEqual([['ref_type', '=', 'Task'], ['ref_id', '=', 'task-id']]);
    expect(url.searchParams.get('sort')).toBe('-created_at');
    fixture.destroy();
  });
  it('prepends one authorized websocket change without refetching the timeline or duplicating it', () => {
    const { fixture, audit, events } = setup(20);
    const event = { title: null, message: null, actionUrl: null, documentName: null, createdAt: '2026-12-07T08:00:00Z', category: 'document.version.recorded', documentType: 'Task', payload: { id: 'task-id', version_id: 'version-50' } } as RealtimeMessage;
    events.next(event);
    events.next(event);
    fixture.detectChanges();
    expect(audit.version).toHaveBeenCalledWith('Task', 'task-id', 'version-50');
    expect(audit.versions).toHaveBeenCalledTimes(1);
    expect(fixture.nativeElement.querySelectorAll('article').length).toBe(20);
    expect(fixture.nativeElement.textContent).toContain('After 50');
    events.next({ ...event, payload: { id: 'another-task', version_id: 'private-version' } });
    expect(audit.version).toHaveBeenCalledTimes(2);
    fixture.destroy();
  });
});
