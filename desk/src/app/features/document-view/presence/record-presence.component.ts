import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { BbAvatar, BbIcon } from '@baobab/ui-angular';
import { filter } from 'rxjs';
import { PRESENCE_CATEGORY, RealtimeService } from '../../../core/realtime/realtime.service';
import { PresenceService, PresentPerson } from './presence.service';

const SHOWN = 3;

/**
 * The other people who have this record open, as avatars beside its title, and a small triangle when one of them has
 * unsaved changes too. Nothing is shown when nobody else is there.
 */
@Component({
  selector: 'app-record-presence',
  imports: [BbAvatar, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (others().length) {
    <div class="flex items-center gap-1.5" role="group" [attr.aria-label]="summary()">
      @if (editingNames(); as editing) {
      <span class="flex text-amber-500" [title]="editing + ' changing this record too'">
        <bb-icon name="triangle-alert" [size]="16" />
      </span>
      }
      <div class="flex -space-x-2">
        @for (person of shown(); track person.user) {
        <span class="relative rounded-full ring-2 ring-background" [title]="person.name + (person.editing ? ' (changing it)' : ' (viewing)')">
          <bb-avatar [name]="person.name" [size]="24" />
          @if (person.editing) {
          <span class="absolute -bottom-0.5 -right-0.5 h-2 w-2 rounded-full bg-amber-500 ring-2 ring-background"></span>
          }
        </span>
        }
        @if (more(); as count) {
        <span class="flex h-6 min-w-6 items-center justify-center rounded-full bg-muted px-1 text-[11px] font-semibold text-muted-foreground ring-2 ring-background"
          [title]="summary()">+{{ count }}</span>
        }
      </div>
    </div>
    }
  `
})
export class RecordPresenceComponent {
  readonly documentType = input.required<string>();
  readonly name = input<string | null | undefined>();
  /** Whether this person has unsaved changes. */
  readonly editing = input(false);

  private readonly presence = inject(PresenceService);
  private readonly realtime = inject(RealtimeService);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly others = signal<PresentPerson[]>([]);
  protected readonly shown = computed(() => this.others().slice(0, SHOWN));
  protected readonly more = computed(() => Math.max(0, this.others().length - SHOWN));
  protected readonly summary = computed(() => {
    const names = this.others().map(person => person.name);
    return names.length ? `Also here: ${names.join(', ')}` : '';
  });
  protected readonly editingNames = computed(() => {
    const names = this.others().filter(person => person.editing).map(person => person.name);
    if (!names.length) return null;
    return names.length === 1 ? `${names[0]} is` : `${names.slice(0, -1).join(', ')} and ${names.at(-1)} are`;
  });

  private open: { type: string; name: string } | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    // A new record: leave the last one, say this one is open.
    effect(() => {
      const type = this.documentType();
      const name = this.name();
      untracked(() => this.switchTo(type, name ?? null));
    });
    // Starting or stopping changes is told at once, so others see the triangle without waiting.
    effect(() => {
      this.editing();
      untracked(() => this.beat());
    });
    // Someone arrived, left or started changing it: ask again.
    this.realtime.documentEvents$.pipe(
      filter(message => message.category === PRESENCE_CATEGORY && !!this.open
        && message.payload?.['document_type'] === this.open.type && message.payload?.['name'] === this.open.name),
      takeUntilDestroyed()
    ).subscribe(() => this.beat());
    this.destroyRef.onDestroy(() => this.switchTo(null, null));
  }

  private switchTo(type: string | null, name: string | null): void {
    if (this.open && (this.open.type !== type || this.open.name !== name)) {
      this.presence.leave(this.open.type, this.open.name).subscribe({ error: () => undefined });
      this.open = null;
      this.others.set([]);
    }
    if (type && name && !this.open) {
      this.open = { type, name };
      this.beat();
    }
    if (!this.open) this.stopTimer();
  }

  private beat(): void {
    const open = this.open;
    if (!open) return;
    this.stopTimer();
    this.presence.here(open.type, open.name, this.editing()).subscribe({
      next: answer => {
        if (this.open !== open) return;
        this.others.set(answer.others ?? []);
        this.schedule(answer.heartbeat_seconds);
      },
      // Not allowed, or the record went away: show nobody and stop asking.
      error: () => this.others.set([])
    });
  }

  private schedule(seconds: number): void {
    this.stopTimer();
    this.timer = setTimeout(() => this.beat(), Math.max(5, seconds || 20) * 1000);
  }

  private stopTimer(): void {
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
  }
}
