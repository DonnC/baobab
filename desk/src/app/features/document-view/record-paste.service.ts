import { Injectable, inject } from '@angular/core';
import { Router } from '@angular/router';

import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { DocumentDraftStateService } from './document-draft-state.service';

/** How vant-flow's `copyRecord` starts. Checked here so that pasting does not need the form engine loaded. */
const COPIED_RECORD = '{"copied":"record"';
const TYPING = 'input, textarea, select, [contenteditable="true"], .monaco-editor';

/** Pasting a copied record anywhere in Desk opens a new form with its values; the form keeps what fits. Nothing is saved. */
@Injectable({ providedIn: 'root' })
export class RecordPasteService {
  private readonly router = inject(Router);
  private readonly drafts = inject(DocumentDraftStateService);

  paste(event: ClipboardEvent): void {
    const text = event.clipboardData?.getData('text/plain') ?? '';
    const typing = event.target instanceof Element && event.target.closest(TYPING);
    if (event.defaultPrevented || typing || !text.startsWith(COPIED_RECORD)) return;
    let copied: { document_type?: unknown; values?: unknown };
    try {
      copied = JSON.parse(text);
    } catch {
      return;
    }
    const { document_type: type, values } = copied;
    if (typeof type !== 'string' || !type || !values || typeof values !== 'object') return;
    event.preventDefault();
    this.drafts.setCopyDraft(type, values as Record<string, unknown>);
    void this.router.navigate(['/', DESK_ROUTE, APP_ROUTE, type, 'new']).then(() => this.drafts.pasted.update(count => count + 1));
  }
}
