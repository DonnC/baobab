import { TestBed } from '@angular/core/testing';
import { of, Subject } from 'rxjs';
import { RecordPresenceComponent } from './record-presence.component';
import { PresenceService, PresentPerson } from './presence.service';
import { PRESENCE_CATEGORY, RealtimeService } from '../../../core/realtime/realtime.service';
import { RealtimeMessage } from '../../../data-access/models/baobab-api.models';

describe('Who else has a record open', () => {
  function person(name: string, editing = false): PresentPerson {
    return { user: name.toLowerCase() + '@example.com', name, editing, since: '2026-12-31T08:00:00Z' };
  }
  function setup(others: PresentPerson[]) {
    const events = new Subject<RealtimeMessage>();
    const presence = { here: vi.fn().mockReturnValue(of({ others, heartbeat_seconds: 20 })), leave: vi.fn().mockReturnValue(of(undefined)) };
    TestBed.configureTestingModule({ imports: [RecordPresenceComponent], providers: [
      { provide: PresenceService, useValue: presence }, { provide: RealtimeService, useValue: { documentEvents$: events } }] });
    const fixture = TestBed.createComponent(RecordPresenceComponent);
    fixture.componentRef.setInput('documentType', 'Loan');
    fixture.componentRef.setInput('name', 'LN-1');
    fixture.detectChanges();
    return { fixture, presence, events };
  }

  it('shows nothing when nobody else is there', () => {
    const { fixture, presence } = setup([]);
    expect(presence.here).toHaveBeenCalledWith('Loan', 'LN-1', false);
    expect(fixture.nativeElement.querySelector('bb-avatar')).toBeNull();
    fixture.destroy();
  });

  it('shows avatars, counts the rest, and a triangle only when someone else is changing it', () => {
    const { fixture } = setup([person('Ana'), person('Ben', true), person('Cara'), person('Dan')]);
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelectorAll('bb-avatar').length).toBe(3);
    expect(element.textContent).toContain('+1');
    expect(element.querySelector('bb-icon')?.parentElement?.getAttribute('title')).toBe('Ben is changing this record too');
    fixture.destroy();
  });

  it('tells the server when this person starts changing it, asks again on a hint, and leaves when closed', () => {
    const { fixture, presence, events } = setup([person('Ana')]);
    expect(fixture.nativeElement.querySelector('bb-icon')).toBeNull();
    fixture.componentRef.setInput('editing', true);
    fixture.detectChanges();
    expect(presence.here).toHaveBeenLastCalledWith('Loan', 'LN-1', true);
    const calls = presence.here.mock.calls.length;
    events.next({ category: PRESENCE_CATEGORY, payload: { document_type: 'Loan', name: 'LN-1' } } as unknown as RealtimeMessage);
    events.next({ category: PRESENCE_CATEGORY, payload: { document_type: 'Loan', name: 'LN-2' } } as unknown as RealtimeMessage);
    expect(presence.here.mock.calls.length).toBe(calls + 1);
    fixture.destroy();
    expect(presence.leave).toHaveBeenCalledWith('Loan', 'LN-1');
  });
});
