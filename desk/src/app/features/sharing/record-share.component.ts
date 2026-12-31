import { ChangeDetectionStrategy, Component, ElementRef, HostListener, effect, inject, input, signal, untracked, viewChild } from '@angular/core';
import { DatePipe } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subject, catchError, debounceTime, of, switchMap } from 'rxjs';
import { BbIcon } from '@baobab/ui-angular';

import { RecordShare, RecordSharingService, ShareAccess, ShareRecipient } from './record-sharing.service';
import { endOfDay, today } from './share-end-date';

const SEARCH_DELAY = 200;

/**
 * The Share button on a record: who it is shared with, and giving it to one more user or role. Its own panel rather
 * than a form dialog, because it lists and changes existing shares and searches people the sharer may not otherwise read.
 */
@Component({
  selector: 'app-record-share',
  imports: [DatePipe, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './record-share.component.html'
})
export class RecordShareComponent {
  readonly documentType = input.required<string>();
  readonly name = input.required<string>();
  /** Nobody gives more than they have: without it, only Can view is offered. */
  readonly canEdit = input(false);
  /** A small icon button with its name on hover, for rows such as the Files list. */
  readonly iconOnly = input(false);

  private readonly sharing = inject(RecordSharingService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly search = viewChild<ElementRef<HTMLInputElement>>('search');

  private readonly searches = new Subject<string>();
  protected readonly open = signal(false);
  protected readonly shares = signal<RecordShare[] | null>(null);
  protected readonly query = signal('');
  protected readonly options = signal<ShareRecipient[]>([]);
  protected readonly active = signal(0);
  protected readonly choosing = signal(false);
  protected readonly chosen = signal<ShareRecipient | null>(null);
  protected readonly access = signal<ShareAccess>('Read');
  /** Set when this person may not share the record, so the panel says so instead of offering a form. */
  protected readonly denied = signal<string | null>(null);
  protected readonly endsOn = signal('');
  protected readonly busy = signal(false);
  protected readonly today = today();

  constructor() {
    this.searches.pipe(
      debounceTime(SEARCH_DELAY),
      switchMap(query => this.open() && this.choosing()
        ? this.sharing.recipients(this.documentType(), this.name(), query.trim()).pipe(catchError(() => of([])))
        : of([] as ShareRecipient[])),
      takeUntilDestroyed()
    ).subscribe(options => { this.options.set(options); this.active.set(0); });
    // Another record opened in the same view starts closed and empty.
    effect(() => { this.documentType(); this.name(); untracked(() => this.close()); });
  }

  @HostListener('document:click', ['$event'])
  protected outside(event: MouseEvent): void {
    if (this.open() && !event.composedPath().includes(this.host.nativeElement)) this.close();
  }

  /** On the document, because a control that saves is disabled meanwhile and loses the focus. */
  @HostListener('document:keydown.escape')
  protected escape(): void {
    if (this.open()) this.close();
  }

  protected toggle(): void {
    if (this.open()) { this.close(); return; }
    this.open.set(true);
    this.denied.set(null);
    this.load();
    setTimeout(() => this.search()?.nativeElement.focus());
  }

  protected close(): void {
    this.open.set(false);
    this.shares.set(null);
    this.reset();
  }

  protected type(value: string): void {
    this.chosen.set(null);
    this.choosing.set(true);
    this.query.set(value);
    this.searches.next(value);
  }

  protected startChoosing(): void {
    this.choosing.set(true);
    if (!this.chosen()) this.searches.next(this.query());
  }

  protected keydown(event: KeyboardEvent): void {
    const options = this.options();
    if (event.key === 'Escape') {
      event.stopPropagation();
      if (this.choosing() && options.length) this.choosing.set(false); else this.close();
      return;
    }
    if (!this.choosing() || !options.length) return;
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      const step = event.key === 'ArrowDown' ? 1 : -1;
      this.active.update(index => (index + step + options.length) % options.length);
    } else if (event.key === 'Enter') {
      event.preventDefault();
      this.choose(options[this.active()]);
    }
  }

  protected choose(recipient: ShareRecipient): void {
    this.chosen.set(recipient);
    this.choosing.set(false);
    this.query.set(recipient.label);
  }

  protected share(): void {
    const recipient = this.chosen();
    if (!recipient || this.busy()) return;
    this.save(recipient.recipientType, recipient.id, this.access(), endOfDay(this.endsOn()), () => this.reset());
  }

  /** Changes what someone may do, keeping when their share ends. */
  protected change(share: RecordShare, access: string): void {
    this.save(share.recipientType, share.recipient, access as ShareAccess, share.expiresAt);
  }

  protected revoke(share: RecordShare): void {
    if (this.busy()) return;
    this.busy.set(true);
    this.sharing.revoke(this.documentType(), this.name(), share.id).subscribe({
      next: () => { this.busy.set(false); this.load(); },
      error: () => this.busy.set(false)
    });
  }

  private save(recipientType: ShareRecipient['recipientType'], recipient: string, access: ShareAccess,
               expiresAt: string | null, done?: () => void): void {
    this.busy.set(true);
    this.sharing.share(this.documentType(), this.name(), { recipientType, recipient, access, expiresAt }).subscribe({
      next: () => {
        this.busy.set(false);
        done?.();
        this.load();
      },
      // The HTTP interceptor already shows why; the list goes back to what is stored.
      error: () => { this.busy.set(false); this.load(); }
    });
  }

  private load(): void {
    const key = `${this.documentType()}:${this.name()}`;
    this.sharing.shares(this.documentType(), this.name()).subscribe({
      next: shares => { if (this.open() && key === `${this.documentType()}:${this.name()}`) { this.denied.set(null); this.shares.set(shares); } },
      error: (failure: { status?: number }) => {
        this.shares.set(null);
        const file = this.documentType() === 'File';
        this.denied.set(failure?.status === 403 || failure?.status === 404
          ? (file ? 'Only the person who uploaded this file, or someone who can open the record it is attached to, can share it.'
                  : 'You cannot share this record.')
          : 'Sharing could not be loaded. Try again.');
      }
    });
  }

  private reset(): void {
    this.query.set('');
    this.chosen.set(null);
    this.choosing.set(false);
    this.options.set([]);
    this.access.set('Read');
    this.endsOn.set('');
  }
}
