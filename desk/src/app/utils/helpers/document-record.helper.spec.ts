import { buildDocumentRecordFingerprint } from './document-record.helper';

describe('buildDocumentRecordFingerprint', () => {
  const fields = [{ fieldname: 'title', fieldtype: 'Data' }, { fieldname: 'summary', fieldtype: 'Html' }];

  it('ignores what a client script shows in an HTML field', () => {
    expect(buildDocumentRecordFingerprint({ title: 'A', summary: '<p>3 open</p>' }, fields))
      .toBe(buildDocumentRecordFingerprint({ title: 'A' }, fields));
  });

  it('compares the form, which has no id, version or dates, with the saved record', () => {
    expect(buildDocumentRecordFingerprint({ title: 'A' }, fields))
      .toBe(buildDocumentRecordFingerprint({ id: '1', version: 4, title: 'A', modified_at: '2026-12-01' }, fields));
  });

  it('notices a change to any other field', () => {
    expect(buildDocumentRecordFingerprint({ title: 'B' }, fields))
      .not.toBe(buildDocumentRecordFingerprint({ title: 'A' }, fields));
  });

  it('treats a tick stored as true/false like the form\'s 1/0', () => {
    const ticks = [{ fieldname: 'enabled', fieldtype: 'Check' }];
    expect(buildDocumentRecordFingerprint({ enabled: 0 }, ticks)).toBe(buildDocumentRecordFingerprint({ enabled: false }, ticks));
    expect(buildDocumentRecordFingerprint({ enabled: 1 }, ticks)).toBe(buildDocumentRecordFingerprint({ enabled: true }, ticks));
    expect(buildDocumentRecordFingerprint({ enabled: 1 }, ticks)).not.toBe(buildDocumentRecordFingerprint({ enabled: false }, ticks));
  });
});
