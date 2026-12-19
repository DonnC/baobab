import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';

import { DocumentDraftStateService } from './document-draft-state.service';
import { RecordPasteService } from './record-paste.service';

const COPIED = '{"copied":"record","document_type":"Task","values":{"subject":"Pump"}}';

describe('Pasting a record', () => {
  const paste = (text: string, target: Element = document.body) => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const event = { target, defaultPrevented: false, preventDefault: vi.fn(), clipboardData: { getData: () => text } };
    TestBed.inject(RecordPasteService).paste(event as unknown as ClipboardEvent);
    return { navigate, event };
  };

  it('opens a new form with the copied values', () => {
    const { navigate, event } = paste(COPIED);
    expect(navigate).toHaveBeenCalledWith(['/', 'desk', 'app', 'Task', 'new']);
    expect(event.preventDefault).toHaveBeenCalled();
    expect(TestBed.inject(DocumentDraftStateService).consumeDraft('Task')).toEqual({ subject: 'Pump' });
  });

  it.each([['ordinary text', undefined], ['{"copied":"record"', undefined], [COPIED, 'input']])('leaves %s alone (into: %s)', (text, into) => {
    const { navigate, event } = paste(text, into ? document.createElement(into) : undefined);
    expect(navigate).not.toHaveBeenCalled();
    expect(event.preventDefault).not.toHaveBeenCalled();
  });
});
