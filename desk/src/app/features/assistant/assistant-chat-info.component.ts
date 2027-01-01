import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';

/**
 * The line under a chat: where questions go, the document types allowed for the whole chat (each can be taken
 * back), and what the last answer used.
 */
@Component({
  selector: 'app-assistant-chat-info',
  imports: [BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mx-auto flex max-w-3xl flex-wrap items-center gap-x-3 gap-y-1 px-3 pb-2 text-xs text-muted-foreground" data-assistant-info>
      @if (processing()) {
        <span data-assistant-processing>{{ processing() === 'network'
          ? 'Questions and the records it reads go to an AI model on your organization’s network.'
          : 'Questions and the records it reads go to an outside AI service.' }}</span>
      }
      @for (type of allowed(); track type) {
        <span class="inline-flex items-center gap-1 rounded-full border border-border px-2 py-0.5" data-assistant-allowed>
          Reads {{ type }} without asking
          <button type="button" class="hover:text-foreground" (click)="revoke.emit(type)"
            [attr.aria-label]="'Ask again before reading ' + type" [title]="'Ask again before reading ' + type">
            <bb-icon name="x" [size]="11"></bb-icon>
          </button>
        </span>
      }
      @if (tokens(); as used) {
        <span data-assistant-usage>Last answer: {{ used.toLocaleString() }} tokens</span>
      }
    </div>
  `
})
export class AssistantChatInfoComponent {
  readonly processing = input<string | null | undefined>(null);
  readonly allowed = input<string[]>([]);
  readonly tokens = input<number | null>(null);
  readonly revoke = output<string>();
}
