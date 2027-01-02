import { computed, signal } from '@angular/core';

/**
 * Rows ticked on the page shown, by record name. Only that page can be ticked (a list shows a bounded page), and
 * any change to what the list shows clears it, so an action never reaches rows the person can't see.
 */
export class ListSelection {
  private readonly ticked = signal<ReadonlySet<string>>(new Set());
  readonly names = computed(() => [...this.ticked()]);
  readonly count = computed(() => this.ticked().size);

  has(name: string): boolean {
    return this.ticked().has(name);
  }

  toggle(name: string): void {
    const next = new Set(this.ticked());
    if (!next.delete(name)) next.add(name);
    this.ticked.set(next);
  }

  /** Ticks every row shown, or clears them when all are already ticked. */
  toggleAll(names: readonly string[]): void {
    this.ticked.set(names.length && names.every(name => this.has(name)) ? new Set() : new Set(names));
  }

  allOf(names: readonly string[]): boolean {
    return names.length > 0 && names.every(name => this.has(name));
  }

  clear(): void {
    if (this.ticked().size) this.ticked.set(new Set());
  }
}
