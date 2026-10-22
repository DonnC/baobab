import { Injectable } from '@angular/core';

@Injectable({ providedIn: 'root' })
export class DocumentDraftStateService {
  private readonly drafts = new Map<string, Record<string, unknown>>();

  setCopyDraft(doctype: string, payload: Record<string, unknown>): void {
    this.drafts.set(doctype, structuredClone(payload));
  }

  consumeDraft(doctype: string): Record<string, unknown> | null {
    const draft = this.drafts.get(doctype) ?? null;
    this.drafts.delete(doctype);
    return draft ? structuredClone(draft) : null;
  }

  clearDraft(doctype: string): void {
    this.drafts.delete(doctype);
  }
}
