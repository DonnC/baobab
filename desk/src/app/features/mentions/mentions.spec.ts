import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { insertAtMention, mentionQuery, readMentions, storeMentions, writeMention } from '../../utils/helpers/mention.helper';
import { RecordSharingService } from '../sharing/record-sharing.service';
import { MentionInputComponent } from './mention-input.component';
import { MentionTextComponent } from './mention-text.component';
import { MentionChoice, MentionsService } from './mentions.service';

const id = (digit: string) => `${digit.repeat(8)}-1111-1111-1111-111111111111`;
const ana = { type: 'User', id: id('a'), label: 'Ana' };
const anaMoyo = { type: 'User', id: id('b'), label: 'Ana Moyo' };
const task = { type: 'Task', id: id('c'), label: 'TSK-1' };

describe('Mentions in a text', () => {
  it('store the longest name typed, and only whole names', () => {
    expect(storeMentions('@Ana Moyo and @Ana, not @Anabel', [ana, anaMoyo])).toBe(`${writeMention(anaMoyo)} and ${writeMention(ana)}, not @Anabel`);
    expect(storeMentions('a@Anab', [])).toBe('a@Anab');
  });

  it('read back as text and mentions in order', () => {
    expect(readMentions(`Hi ${writeMention(ana)}, see ${writeMention(task)}`)).toEqual(['Hi ', ana, ', see ', task]);
    expect(readMentions('mail a@b.c @[User:x|y]')).toEqual(['mail a@b.c @[User:x|y]']);
  });

  it('search only after an @ that starts a word and is not a finished mention', () => {
    expect(mentionQuery('Hi @an', 6, [])).toBe('an');
    expect(mentionQuery('a@an', 4, [])).toBeNull();
    expect(mentionQuery('@Ana thanks', 11, [ana])).toBeNull();
    expect(insertAtMention('Hi @an there', 6, 'Ana')).toEqual({ text: 'Hi @Ana there', caret: 8 });
  });

  it('show people as names and records as links', () => {
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    const fixture = TestBed.createComponent(MentionTextComponent);
    fixture.componentRef.setInput('text', `Hi ${writeMention(ana)},\nsee ${writeMention(task)}`);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toBe('Hi @Ana,\nsee TSK-1');
    expect(fixture.nativeElement.querySelector('a').getAttribute('href')).toBe(`/desk/app/Task/${task.id}`);
  });
});

describe('The mention box', () => {
  const closed: MentionChoice = { kind: 'person', ...ana, detail: 'ana@example.org', canOpen: false };
  const type: MentionChoice = { kind: 'type', type: 'Task', id: 'Task', label: 'Task', detail: '', canOpen: true };
  const record: MentionChoice = { kind: 'record', ...task, detail: 'Fix the pump', canOpen: true };

  function setup(canShare = true) {
    jasmine.clock().install().mockDate();
    const mentions = { search: jasmine.createSpy().and.returnValue(of([closed, type])), records: jasmine.createSpy().and.returnValue(of([record])) };
    const sharing = { share: jasmine.createSpy().and.returnValue(of({})) };
    TestBed.configureTestingModule({ providers: [{ provide: MentionsService, useValue: mentions }, { provide: RecordSharingService, useValue: sharing }] });
    const fixture = TestBed.createComponent(MentionInputComponent);
    fixture.componentRef.setInput('documentType', 'Task');
    fixture.componentRef.setInput('name', 'TSK-9');
    fixture.componentRef.setInput('canShare', canShare);
    fixture.detectChanges();
    const box: HTMLTextAreaElement = fixture.nativeElement.querySelector('textarea');
    const settle = () => { jasmine.clock().tick(250); fixture.detectChanges(); };
    const type_ = (text: string) => { box.value = text; box.setSelectionRange(text.length, text.length); box.dispatchEvent(new Event('input')); settle(); };
    const press = (key: string) => { box.dispatchEvent(new KeyboardEvent('keydown', { key })); settle(); };
    return { fixture, box, type: type_, press, mentions, sharing };
  }

  afterEach(() => jasmine.clock().uninstall());

  it('says who cannot open the record, and shares it with them', () => {
    const { fixture, box, type: write, press, sharing } = setup();
    write('Hi @an');
    press('Enter');
    expect(box.value).toBe('Hi @Ana ');
    expect(fixture.componentInstance.stored()).toBe(`Hi ${writeMention(ana)} `);
    expect(fixture.nativeElement.querySelector('[role=status]').textContent).toContain(`Ana can't open this record`);

    fixture.nativeElement.querySelector('[role=status] button').click();
    fixture.detectChanges();
    expect(sharing.share).toHaveBeenCalledWith('Task', 'TSK-9', { recipientType: 'User', recipient: ana.id, access: 'Read', expiresAt: null });
    expect(fixture.nativeElement.querySelector('[role=status]')).toBeNull();
  });

  it('offers Share only to those who may', () => {
    const { fixture, type: write, press } = setup(false);
    write('@an');
    press('Enter');
    expect(fixture.nativeElement.querySelector('[role=status] button')).toBeNull();
  });

  it('finds a record by its document type', () => {
    const { fixture, box, type: write, press, mentions } = setup();
    write('See @ta');
    press('ArrowDown');
    press('Enter');
    expect(box.value).toBe('See @Task: ');
    // Enter before the search returns takes nothing from the earlier list.
    box.value = 'See @Task: zzz'; box.setSelectionRange(14, 14); box.dispatchEvent(new Event('input')); fixture.detectChanges();
    expect(fixture.nativeElement.querySelectorAll('li').length).toBe(0);
    write('See @Task: pump');
    expect(mentions.records).toHaveBeenCalledWith('Task', 'pump');
    press('Enter');
    expect(box.value).toBe('See @TSK-1 ');
    expect(fixture.componentInstance.stored()).toBe(`See ${writeMention(task)} `);
  });
});
