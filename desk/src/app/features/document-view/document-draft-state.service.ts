import { Injectable } from '@angular/core';

@Injectable({ providedIn: 'root' })
export class DocumentDraftStateService {
  private readonly drafts = new Map<string, Record<string, unknown>>();

  setCopyDraft(documentType: string, payload: Record<string, unknown>): void {
    this.drafts.set(documentType, structuredClone(payload));
  }

  consumeDraft(documentType: string): Record<string, unknown> | null {
    const draft = this.drafts.get(documentType) ?? null;
    this.drafts.delete(documentType);
    return draft ? structuredClone(draft) : null;
  }

  clearDraft(documentType: string): void {
    this.drafts.delete(documentType);
  }

  clearAll(): void {
    this.drafts.clear();
  }
}
