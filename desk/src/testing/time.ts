import { ComponentFixture } from '@angular/core/testing';

export type Tick = (ms?: number) => Promise<void>;

/** Runs a test on a clock it moves itself: `await tick(ms)` runs the timers due by then and the promises they settle. */
export function fakeTime(test: (tick: Tick) => Promise<void>): () => Promise<void> {
  return async () => {
    vi.useFakeTimers();
    try {
      await test(async (ms = 0) => {
        await vi.advanceTimersByTimeAsync(ms);
        await settle();
      });
    } finally {
      vi.useRealTimers();
    }
  };
}

async function settle(): Promise<void> {
  for (let turn = 0; turn < 20; turn++) await Promise.resolve();
}

/** Waits for what the component started to load with promises, then draws it. */
export async function loaded(fixture: ComponentFixture<unknown>): Promise<void> {
  await new Promise(resolve => setTimeout(resolve));
  await fixture.whenStable();
}
