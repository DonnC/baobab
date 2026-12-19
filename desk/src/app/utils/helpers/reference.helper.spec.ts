import { findErrorCode, findReference, issueReference } from './reference.helper';

describe('references', () => {
  it('finds one in what people paste', () => {
    expect(findReference('Something went wrong on the server. (BB-90, 7K4M2Q)')).toBe('7K4M2Q');
    expect(findReference('7kom2l')).toBe('7K0M21');
    expect(findReference('iss-9f3a21c7')).toBe('ISS-9F3A21C7');
    for (const text of ['Task TSK-2026-00001', 'planet', '123456', 'invoice']) expect(findReference(text)).toBeNull();
  });

  it('names a failure by its fingerprint', () => {
    expect(issueReference('9f3a21c7deadbeef')).toBe('ISS-9F3A21C7');
    expect(issueReference(undefined)).toBe('');
  });

  it('knows an error code typed alone', () => {
    expect(findErrorCode(' bb-90 ')).toBe('BB-90');
    expect(findErrorCode('TASK-10')).toBe('TASK-10');
    expect(findErrorCode('TSK-2026')).toBeNull();
    expect(findErrorCode('BB-90 again')).toBeNull();
  });
});
