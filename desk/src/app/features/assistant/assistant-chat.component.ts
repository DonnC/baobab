import {
  ChangeDetectionStrategy, Component, DestroyRef, ElementRef, effect, inject, input, model, output, signal, untracked, viewChild
} from '@angular/core';
import { form, FormField, maxLength } from '@angular/forms/signals';
import { Subscription } from 'rxjs';
import { BbIcon } from '@baobab/ui-angular';
import { renderAssistantMarkdown } from './assistant-markdown';
import { AssistantChatInfoComponent } from './assistant-chat-info.component';
import {
  ApprovalDecision, AssistantApproval, AssistantEvent, AssistantItem, AssistantService
} from './assistant.service';

/** A record the chat is about; the assistant sees its values with every question. */
/** The form a chat sits beside: a saved record, or a new one (no name) whose unsaved values `draft` reads. */
export interface AssistantRecord { documentType: string; name: string | null; draft?: () => Record<string, unknown>; }

const KIND_LABELS: Record<string, string> = { READ: 'Read data', WRITE: 'Change data', SQL: 'Run a query' };

/**
 * One assistant conversation: messages, streamed answers, the tools it used, and approval cards for data actions.
 * Used by the Assistant page (general chat) and the record panel (chat about the open record).
 */
@Component({
  selector: 'app-assistant-chat',
  imports: [FormField, BbIcon, AssistantChatInfoComponent],
  templateUrl: './assistant-chat.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex min-h-0 flex-1 flex-col' }
})
export class AssistantChatComponent {
  private readonly assistant = inject(AssistantService);
  private readonly scroller = viewChild<ElementRef<HTMLElement>>('scroller');

  /** The conversation shown; null starts a new one. Updated when the server creates it. */
  readonly conversation = model<string | null>(null);
  /** Set for a chat beside a form. */
  readonly record = input<AssistantRecord | null>(null);
  readonly placeholder = input('Ask about Baobab, your documents or your data');
  /** Whether suggested values can be applied here: only beside the record's form. */
  readonly applyable = input(false);
  /** Shown instead of the message box when this chat is read-only here, such as a record chat on the Assistant page. */
  readonly notice = input<string | null>(null);
  /** Values the assistant proposes for the open form; the host applies them. */
  readonly applyProposal = output<Record<string, unknown>>();
  /** A conversation was created, answered or renamed. */
  readonly changed = output<void>();

  readonly items = signal<AssistantItem[]>([]);
  /** Document types allowed for the whole chat, and the tokens the last answer used. */
  readonly allowed = signal<string[]>([]);
  readonly lastTokens = signal<number | null>(null);
  /** Where earlier messages continue from, when there are any. */
  readonly earlierBefore = signal<string | null>(null);
  protected readonly processing = () => this.assistant.status()?.processing ?? null;
  readonly busy = signal(false);
  readonly loading = signal(false);
  readonly draft = signal('');
  protected readonly message = form(this.draft, path => maxLength(path, 8000));
  readonly kindLabels = KIND_LABELS;
  private created: string | null = null;
  private running: Subscription | null = null;

  constructor() {
    effect(() => {
      const id = this.conversation();
      untracked(() => this.open(id));
    });
    inject(DestroyRef).onDestroy(() => this.running?.unsubscribe());
  }

  protected html(text: string): string {
    return renderAssistantMarkdown(text);
  }

  protected changes(item: AssistantApproval): { field: string; before: string; after: string }[] {
    return Object.entries(item.changes ?? {}).map(([field, change]) => {
      const value = change as { before?: unknown; after?: unknown };
      const isPair = value && typeof value === 'object' && ('before' in value || 'after' in value);
      return { field, before: isPair ? show(value.before) : '', after: show(isPair ? value.after : change) };
    });
  }

  protected proposalEntries(values: Record<string, unknown>, labels?: Record<string, string>): { field: string; label: string; value: string }[] {
    return Object.entries(values ?? {}).map(([field, value]) => ({ field, label: labels?.[field] || field, value: show(value) }));
  }

  protected onKey(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      this.send();
    }
  }

  send(): void {
    const message = this.draft().trim();
    if (!message || this.busy()) return;
    this.draft.set('');
    this.items.update(items => [...items, { role: 'user', text: message }]);
    const record = this.record();
    this.run(this.assistant.ask(message, this.conversation(), this.conversation() ? null : record, record?.name ? undefined : record?.draft?.()));
  }

  decide(item: AssistantApproval, decision: ApprovalDecision): void {
    const id = this.conversation();
    if (!id || this.busy()) return;
    const status = decision === 'deny' ? 'denied' : decision === 'allow_chat' ? 'allowed_for_chat' : 'allowed';
    this.items.update(items => items.map(entry => entry.role === 'approval' && entry.call_id === item.call_id ? { ...entry, status } : entry));
    if (decision === 'allow_chat' && item.document_type && !this.allowed().includes(item.document_type)) {
      this.allowed.update(types => [...types, item.document_type as string].sort());
    }
    this.run(this.assistant.decide(id, item.call_id, decision));
  }

  apply(item: Extract<AssistantItem, { role: 'proposal' }>): void {
    if (item.applied) return;
    this.applyProposal.emit(item.values);
    this.items.update(items => items.map(other => other === item ? { ...item, applied: true } : other));
    const conversation = this.conversation();
    if (conversation && item.id) this.assistant.applied(conversation, item.id).subscribe({ error: () => undefined });
  }

  /** Adds the page of messages before those shown. */
  showEarlier(): void {
    const id = this.conversation();
    const before = this.earlierBefore();
    if (!id || !before) return;
    this.assistant.conversation(id, before).subscribe(page => {
      this.items.update(items => [...(page.messages ?? []), ...items]);
      this.earlierBefore.set(page.earlier ? page.before ?? null : null);
    });
  }

  /** Takes back "allow for this chat" for a document type. */
  revoke(documentType: string): void {
    const id = this.conversation();
    if (!id) return;
    this.assistant.revokeReads(id, documentType).subscribe(result => this.allowed.set(result.allowed_reads ?? []));
  }

  /** Ends the answer: closing its request stops the server before the next model step or tool, and the provider's stream. */
  stop(): void {
    if (!this.running) return;
    this.running.unsubscribe();
    this.running = null;
    this.busy.set(false);
    this.items.update(items => {
      const last = items[items.length - 1];
      return last?.role === 'assistant' ? [...items.slice(0, -1), { ...last, text: last.text + '\n\n(Stopped.)' }] : items;
    });
    this.changed.emit();
  }

  private open(id: string | null): void {
    if (id && id === this.created) return;
    this.running?.unsubscribe();
    this.busy.set(false);
    this.created = null;
    this.items.set([]);
    this.allowed.set([]);
    this.lastTokens.set(null);
    this.earlierBefore.set(null);
    if (!id) return;
    this.loading.set(true);
    this.assistant.conversation(id).subscribe({
      next: conversation => {
        this.items.set(conversation.messages ?? []);
        this.allowed.set(conversation.allowed_reads ?? []);
        this.earlierBefore.set(conversation.earlier ? conversation.before ?? null : null);
        this.loading.set(false);
        this.scroll();
      },
      error: () => {
        this.loading.set(false);
        this.items.set([{ role: 'error', code: 'BB-31', message: 'This conversation could not be opened.' }]);
      }
    });
  }

  private run(events: ReturnType<AssistantService['ask']>): void {
    this.busy.set(true);
    this.scroll();
    this.running = events.subscribe({
      next: event => this.handle(event),
      complete: () => {
        this.busy.set(false);
        this.running = null;
        this.changed.emit();
      }
    });
  }

  private handle(event: AssistantEvent): void {
    switch (event.event) {
      case 'conversation':
        this.created = event.data.id;
        this.conversation.set(event.data.id);
        this.changed.emit();
        break;
      case 'text':
        this.items.update(items => {
          const last = items[items.length - 1];
          if (last?.role === 'assistant') return [...items.slice(0, -1), { role: 'assistant', text: last.text + event.data.text }];
          return [...items, { role: 'assistant', text: event.data.text }];
        });
        break;
      case 'redact': {
        // The server withheld the answer streamed so far; show its replacement instead.
        const text = event.data.text;
        this.items.update(items => {
          const last = items[items.length - 1];
          return last?.role === 'assistant' ? [...items.slice(0, -1), { role: 'assistant', text }] : [...items, { role: 'assistant', text }];
        });
        break;
      }
      case 'activity':
        this.items.update(items => [...items, { role: 'activity', summary: event.data.summary }]);
        break;
      case 'approval':
        this.items.update(items => [...items, { role: 'approval', ...event.data, status: 'pending' }]);
        break;
      case 'proposal':
        this.items.update(items => [...items, { role: 'proposal', id: event.data.id, values: event.data.values, labels: event.data.labels, reason: event.data.reason }]);
        break;
      case 'error':
        this.items.update(items => [...items, { role: 'error', code: event.data.code, message: event.data.message }]);
        break;
      case 'done': {
        const usage = event.data.usage ?? {};
        const total = (usage['input_tokens'] ?? 0) + (usage['output_tokens'] ?? 0);
        if (total > 0) this.lastTokens.set(total);
        break;
      }
    }
    this.scroll();
  }

  private scroll(): void {
    queueMicrotask(() => requestAnimationFrame(() => {
      const element = this.scroller()?.nativeElement;
      if (element) element.scrollTop = element.scrollHeight;
    }));
  }
}

function show(value: unknown): string {
  if (value === null || value === undefined || value === '') return '—';
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}
