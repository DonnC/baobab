import { VfFormContext } from 'vant-flow';

import { promptNotify } from './notification-form-options';

describe('Notify', () => {
  it('asks for people from a search and sends to the people and roles chosen', async () => {
    const prompt = vi.fn().mockResolvedValue({ to: ['ann@example.org', 'role:Stock Manager'], subject: 'Low stock' });
    const request = await promptNotify({ prompt } as unknown as VfFormContext, 'Item', 'ITEM-1', 'Bolts', false);
    expect(prompt.mock.calls[0][0][0]).toMatchObject({ fieldname: 'to', fieldtype: 'MultiSelect', link_config: { data_source: '/api/notifications/recipients' } });
    expect(request?.recipients).toEqual(['ann@example.org', 'role:Stock Manager']);
  });
});
