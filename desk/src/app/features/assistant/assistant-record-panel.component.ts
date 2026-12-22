import { ChangeDetectionStrategy, Component, effect, inject, input, model, output, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { BbIcon } from '@baobab/ui-angular';
import { ASSISTANT_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { AssistantChatComponent } from './assistant-chat.component';
import { AssistantService } from './assistant.service';
import { ResizablePanelDirective } from '../../shared/ui/resizable/resizable-panel.directive';

/**
 * The chat beside a form, opened by the Assistant button in the record header. For a saved record it resumes the user's latest chat
 * about it; for a new record it starts a fresh chat that sees the unsaved values and moves onto the record once it is saved.
 * Suggested values are applied to the open form and saved through the usual Save.
 */
@Component({
  selector: 'app-assistant-record-panel',
  imports: [ResizablePanelDirective, RouterLink, BbIcon, AssistantChatComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'contents' },
  template: `
    <button type="button" class="absolute inset-0 z-20 bg-background/40 lg:hidden" title="Close the assistant" (click)="closed.emit()"></button>
    <aside data-assistant-panel aria-label="Assistant" bbResizablePanel="assistant"
      class="absolute inset-y-0 right-0 z-30 flex w-[min(26rem,calc(100vw-3rem))] flex-col border-l border-border bg-card shadow-xl lg:relative lg:z-auto lg:w-96 lg:shadow-none">
      <div class="flex h-11 shrink-0 items-center justify-between gap-2 border-b border-border px-3">
        <div class="flex min-w-0 items-center gap-2">
          <bb-icon name="sparkles" [size]="15"></bb-icon>
          <span class="truncate text-xs font-semibold text-foreground">Assistant · {{ name() ?? 'New ' + documentType() }}</span>
        </div>
        <div class="flex items-center gap-1">
          <button type="button" (click)="conversation.set(null)" [title]="name() ? 'New chat about this record' : 'New chat'"
            class="flex h-7 w-7 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground">
            <bb-icon name="plus" [size]="14"></bb-icon><span class="sr-only">New chat</span>
          </button>
          @if (conversation()) {
          <a [routerLink]="['/', desk, assistantRoute, conversation()]" title="Open in the Assistant page"
            class="flex h-7 w-7 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground">
            <bb-icon name="external-link" [size]="14"></bb-icon><span class="sr-only">Open in the Assistant page</span>
          </a>
          }
          <button type="button" (click)="closed.emit()" title="Close"
            class="flex h-7 w-7 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground">
            <bb-icon name="x" [size]="14"></bb-icon><span class="sr-only">Close</span>
          </button>
        </div>
      </div>
      @if (ready()) {
      <app-assistant-chat class="min-h-0 flex-1" [(conversation)]="conversation"
        [record]="{ documentType: documentType(), name: name(), draft: draft() ?? undefined }"
        [placeholder]="name() ? 'Ask about this record' : 'Ask for help filling in this ' + documentType()" [applyable]="true" (applyProposal)="apply.emit($event)" />
      }
    </aside>
  `
})
export class AssistantRecordPanelComponent {
  private readonly assistant = inject(AssistantService);
  readonly documentType = input.required<string>();
  /** The saved record's name; null for a new record. */
  readonly name = input.required<string | null>();
  /** Reads a new record's unsaved form values, sent with each question. */
  readonly draft = input<(() => Record<string, unknown>) | null>(null);
  /** A chat about this record to open, such as one followed from the Assistant page; the latest otherwise. */
  readonly preferred = input<string | null>(null);
  readonly closed = output<void>();
  readonly apply = output<Record<string, unknown>>();
  readonly conversation = model<string | null>(null);
  readonly ready = signal(false);
  protected readonly desk = DESK_ROUTE;
  protected readonly assistantRoute = ASSISTANT_ROUTE;

  constructor() {
    effect(() => {
      const documentType = this.documentType();
      const name = this.name();
      const preferred = this.preferred();
      untracked(() => {
        this.ready.set(false);
        if (!name) {
          this.conversation.set(null);
          this.ready.set(true);
          return;
        }
        this.assistant.conversations(documentType, name).subscribe({
          next: list => {
            this.conversation.set(list.find(item => item.id === preferred)?.id ?? list[0]?.id ?? null);
            this.ready.set(true);
          },
          error: () => { this.conversation.set(null); this.ready.set(true); }
        });
      });
    });
  }
}
