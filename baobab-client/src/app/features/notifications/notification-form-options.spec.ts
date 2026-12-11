import { parseRecipients } from './notification-form-options';

describe('parseRecipients', () => {
  it('reads emails and roles separated by commas or new lines', () => {
    expect(parseRecipients('ann@example.org, role:Stock Manager\nbob@example.org;'))
      .toEqual(['ann@example.org', { kind: 'role', value: 'Stock Manager' }, 'bob@example.org']);
  });
});
