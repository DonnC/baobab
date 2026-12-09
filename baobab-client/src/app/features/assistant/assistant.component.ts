import { Location } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { Datetime } from '../../shared/ui/datetime/datetime';
import { ASSISTANT_ROUTE, CORE_DOCUMENTS_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { AssistantChatComponent } from './assistant-chat.component';
import { AI_SETTINGS_DOCUMENT_TYPE, AssistantConversation, AssistantService } from './assistant.service';

/**
 * The Assistant page: the user's own conversations on the left, the open one on the right. Conversations are
 * private to their owner. Record chats started from a form appear here too and can be continued.
 */
@Component({
  selector: 'app-assistant',
  imports: [RouterLink, IconComponent, Datetime, AssistantChatComponent],
  templateUrl: './assistant.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex min-h-0 flex-1 overflow-hidden' }
})
export class AssistantComponent {
  private readonly assistant = inject(AssistantService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly location = inject(Location);
  private readonly destroy = inject(DestroyRef);
  private readonly overlay = inject(OverlayManagerService);

  readonly status = this.assistant.status;
  readonly ready = signal(false);
  readonly conversations = signal<AssistantConversation[]>([]);
  readonly selected = signal<string | null>(null);
  /** A record chat is continued beside its record, where its suggestions can be applied; here it is read-only. */
  readonly selectedRecord = computed(() => {
    const conversation = this.conversations().find(item => item.id === this.selected());
    return conversation?.mode === 'record' && conversation.document_type && conversation.record_name ? conversation : null;
  });
  /** A chat about a new record that was never saved: there is no form left to apply its suggestions to. */
  readonly selectedDraft = computed(() => {
    const conversation = this.conversations().find(item => item.id === this.selected());
    return conversation?.mode === 'draft' ? conversation : null;
  });
  readonly settingsLink = ['/', DESK_ROUTE, CORE_DOCUMENTS_ROUTE, AI_SETTINGS_DOCUMENT_TYPE];
  readonly available = computed(() => this.assistant.available(this.status()));
  readonly unavailableReason = computed(() => {
    const status = this.status();
    if (!status) return 'The assistant could not be reached.';
    if (!status.site_enabled) return 'The assistant is turned off for this site.';
    if (!status.can_use) return 'You do not have permission to use the assistant. Ask an administrator.';
    if (!status.enabled) return status.can_configure ? 'The assistant is off for this workspace. Turn it on in AI Settings.'
      : 'The assistant is off for this workspace.';
    if (!status.configured) return status.can_configure ? 'Choose a provider, model and API key in AI Settings.'
      : 'The assistant is not set up yet. Ask an administrator.';
    return '';
  });

  constructor() {
    void this.assistant.loadStatus(true).then(() => {
      this.ready.set(true);
      if (this.available()) this.refresh();
    });
    this.route.paramMap.pipe(takeUntilDestroyed(this.destroy)).subscribe(params => this.selected.set(params.get('id')));
  }

  refresh(): void {
    this.assistant.conversations().subscribe(list => this.conversations.set(list));
  }

  open(id: string | null): void {
    void this.router.navigate(id ? ['/', DESK_ROUTE, ASSISTANT_ROUTE, id] : ['/', DESK_ROUTE, ASSISTANT_ROUTE]);
  }

  /**
   * The chat created a conversation: show it in the address bar without navigating. `assistant` and
   * `assistant/:id` are separate routes, so navigating would replace this page and drop the answer still streaming.
   */
  onConversation(id: string | null): void {
    if (id && id !== this.selected()) {
      this.selected.set(id);
      this.location.replaceState(this.router.serializeUrl(this.router.createUrlTree(['/', DESK_ROUTE, ASSISTANT_ROUTE, id])));
    }
  }

  /** Removes a chat from the user's lists after they confirm. It is kept, not deleted. */
  archive(conversation: AssistantConversation, event: Event): void {
    event.stopPropagation();
    this.overlay.confirm(`Archive "${conversation.title || 'this chat'}"? It leaves your chat list and can no longer be continued. `
      + 'It is kept for your organization\'s records.', 'Archive chat').subscribe(confirmed => {
      if (!confirmed) return;
      this.assistant.archive(conversation.id).subscribe(() => {
        if (this.selected() === conversation.id) this.open(null);
        this.refresh();
      });
    });
  }

  recordLink(conversation: AssistantConversation): string[] | null {
    if (!conversation.document_type || !conversation.record_name) return null;
    return ['/', DESK_ROUTE, CORE_DOCUMENTS_ROUTE, conversation.document_type, conversation.record_name];
  }
}
