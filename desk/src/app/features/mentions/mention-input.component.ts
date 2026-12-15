import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, inject, input, model, signal, untracked, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subject, catchError, debounceTime, of, switchMap } from 'rxjs';

import { IconComponent } from '../../shared/ui/icon/icon.component';
import { Mention, insertAtMention, mentionLabel, mentionQuery, storeMentions } from '../../utils/helpers/mention.helper';
import { RecordSharingService } from '../sharing/record-sharing.service';
import { MentionChoice, MentionsService } from './mentions.service';

const SEARCH_DELAY = 200;

const fits = (option: MentionChoice, term: string): boolean =>
  `${option.label} ${option.detail}`.toLowerCase().includes(term.toLowerCase());

/**
 * A text box where `@` offers people, then records of a document type. The box shows plain `@Ana Moyo`; `stored()`
 * gives the text to save. Someone who cannot open the record can be given access here, by those who may share it.
 */
@Component({
  selector: 'app-mention-input',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'block' },
  templateUrl: './mention-input.component.html'
})
export class MentionInputComponent {
  readonly documentType = input.required<string>();
  readonly name = input.required<string>();
  readonly canShare = input(false);
  readonly placeholder = input('');
  readonly text = model('');

  private readonly mentions = inject(MentionsService);
  private readonly sharing = inject(RecordSharingService);
  private readonly box = viewChild.required<ElementRef<HTMLTextAreaElement>>('box');
  private readonly menu = viewChild<ElementRef<HTMLElement>>('menu');
  private readonly searches = new Subject<string | null>();
  private readonly chosen = signal<Array<Mention & { canOpen: boolean }>>([]);
  /** Document types picked so far by label: after one, `@Task: pump` searches its records. */
  private readonly types = new Map<string, string>();

  protected readonly options = signal<MentionChoice[]>([]);
  protected readonly active = signal(0);
  protected readonly sharingWith = signal<string | null>(null);
  /** People still in the text who cannot open the record. */
  protected readonly closedTo = computed(() => this.chosen().filter(mention => !mention.canOpen && this.text().includes(`@${mention.label}`)));

  constructor() {
    this.searches.pipe(
      debounceTime(SEARCH_DELAY),
      switchMap(query => query === null ? of([]) : this.find(query).pipe(catchError(() => of([])))),
      takeUntilDestroyed()
    ).subscribe(options => { this.options.set(this.query() === null ? [] : options); this.active.set(0); });
    effect(() => { this.documentType(); this.name(); untracked(() => { this.chosen.set([]); this.close(); }); });
    effect(() => this.menu()?.nativeElement.scrollIntoView({ block: 'nearest' }));
    effect(() => { if (!this.text()) untracked(() => this.chosen.set([])); });
  }

  stored(): string {
    return storeMentions(this.text(), this.chosen());
  }

  protected typed(): void {
    this.text.set(this.box().nativeElement.value);
    this.look();
  }

  /** The caret may have moved into or out of a mention. */
  protected look(): void {
    const query = this.query();
    // Until the new results arrive, only choices that still fit: Enter must never take one from an earlier search.
    this.options.update(current => query === null ? [] : current.filter(option => fits(option, this.term(query))));
    this.active.set(0);
    this.searches.next(query);
  }

  protected keydown(event: KeyboardEvent): void {
    const options = this.options();
    if (!options.length) return;
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      this.active.update(index => (index + (event.key === 'ArrowDown' ? 1 : -1) + options.length) % options.length);
    } else if (event.key === 'Enter' || event.key === 'Tab') {
      event.preventDefault();
      this.choose(options[this.active()]);
    } else if (event.key === 'Escape') {
      event.stopPropagation();
      this.close();
    }
  }

  protected keyup(event: KeyboardEvent): void {
    if (['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) this.look();
  }

  protected choose(option: MentionChoice): void {
    const box = this.box().nativeElement;
    const label = option.kind === 'type' ? option.label : this.labelFor(option);
    const next = insertAtMention(box.value, box.selectionStart, label, option.kind === 'type' ? ': ' : ' ');
    if (option.kind === 'type') this.types.set(option.label, option.type);
    else this.chosen.update(current => [...current.filter(mention => mention.label !== label),
      { type: option.type, id: option.id, label, canOpen: option.canOpen }]);
    this.text.set(next.text);
    box.value = next.text;
    box.setSelectionRange(next.caret, next.caret);
    box.focus();
    this.close();
    if (option.kind === 'type') this.look();
  }

  protected share(person: Mention): void {
    this.sharingWith.set(person.id);
    this.sharing.share(this.documentType(), this.name(), { recipientType: 'User', recipient: person.id, access: 'Read', expiresAt: null }).subscribe({
      next: () => {
        this.sharingWith.set(null);
        this.chosen.update(current => current.map(mention => mention.id === person.id ? { ...mention, canOpen: true } : mention));
      },
      // The HTTP interceptor already shows why.
      error: () => this.sharingWith.set(null)
    });
  }

  protected close(): void {
    this.options.set([]);
    this.searches.next(null);
  }

  private find(query: string) {
    const type = this.typeOf(query);
    return type ? this.mentions.records(type[1], this.term(query)) : this.mentions.search(this.documentType(), this.name(), this.term(query));
  }

  private typeOf(query: string): [string, string] | undefined {
    return [...this.types].find(([label]) => query.startsWith(`${label}:`));
  }

  /** What is searched for, without the document type before it. */
  private term(query: string): string {
    return query.slice((this.typeOf(query)?.[0].length ?? -1) + 1).trim();
  }

  private query(): string | null {
    const box = this.box().nativeElement;
    return mentionQuery(box.value, box.selectionStart, this.chosen());
  }

  /** Two people with one name are told apart by email. */
  private labelFor(option: MentionChoice): string {
    const label = mentionLabel(option.label) || option.type;
    const taken = this.chosen().some(mention => mention.label === label && mention.id !== option.id);
    return taken ? mentionLabel(`${label} (${option.detail || option.id.slice(0, 8)})`) : label;
  }
}
