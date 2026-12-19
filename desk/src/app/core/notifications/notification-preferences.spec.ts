import { cellState, toggled } from './notification-preferences';

describe('notification preferences', () => {
  it('mutes and unmutes one event on one channel', () => {
    const muted = toggled([], 'task.assigned', 'email');
    expect(muted).toEqual([{ event: 'task.assigned', channel_type: 'email' }]);
    expect(cellState(muted, 'task.assigned', 'email')).toEqual({ on: false, locked: false });
    expect(toggled(muted, 'task.assigned', 'email')).toEqual([]);
  });

  it('locks cells a whole channel or a whole event already mutes', () => {
    const muted = [{ event: '', channel_type: 'email' }, { event: 'report.ready', channel_type: '' }];
    expect(cellState(muted, 'task.assigned', 'email')).toEqual({ on: false, locked: true });
    expect(cellState(muted, 'report.ready', 'system')).toEqual({ on: false, locked: true });
    expect(cellState(muted, '', 'email')).toEqual({ on: false, locked: false });
    expect(cellState(muted, 'task.assigned', 'system')).toEqual({ on: true, locked: false });
  });
});
