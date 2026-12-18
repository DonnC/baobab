import { Pipe, PipeTransform } from '@angular/core';

/** A calendar date such as `2026-12-04`, as people write it. It has no time zone, so it never moves a day. */
@Pipe({ name: 'due' })
export class Due implements PipeTransform {
  transform(value: string | null | undefined, none = 'No due date'): string {
    const date = new Date((value ?? '').slice(0, 10) + 'T00:00:00');
    return Number.isNaN(date.getTime()) ? none
      : date.toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' });
  }
}

/** Unfinished and past its due date, by the person's own calendar. */
export function isLate(task: { status: string; dueDate: string | null }, now = new Date()): boolean {
  const today = [now.getFullYear(), now.getMonth() + 1, now.getDate()].map(part => String(part).padStart(2, '0')).join('-');
  return task.status !== 'Done' && !!task.dueDate && task.dueDate.slice(0, 10) < today;
}
