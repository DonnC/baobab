import { findErrorCode, findReference, issueReference } from './reference.helper';

describe('References', () => {
  it('are found in what people paste or type', () => {
    expect(findReference('Something went wrong. Reference: REQ-261216-7K4M2QXP.')).toBe('REQ-261216-7K4M2QXP');
    expect(findReference('job 261216 oil00000')).toBe('JOB-261216-01100000');
    expect(findReference('iss-9f3a21c7')).toBe('ISS-9F3A21C7');
    expect(findReference('Task TSK-2026-00001')).toBeNull();
  });

  it('include an error code typed alone', () => {
    expect(findErrorCode(' err-res-007 ')).toBe('ERR-RES-007');
    expect(findErrorCode('an ERR-RES-007 happened')).toBeNull();
  });

  it('name a failure by its fingerprint', () => {
    expect(issueReference('9f3a21c7aa00bb11')).toBe('ISS-9F3A21C7');
    expect(issueReference(undefined)).toBe('');
  });
});
