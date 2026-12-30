import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { DocumentDefinition, VfFormContext, copyRecord } from 'vant-flow';
import { BbOverlay } from '@baobab/ui-angular';
import { BaobabDocumentAction, BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { promptNotify } from '../notifications/notification-form-options';
import { DocumentDraftStateService } from './document-draft-state.service';

/** The record a command acts on, as the form shows it now. */
export interface CommandTarget {
  documentType: string;
  documentName: string | null;
  resourceLabel: string;
  schemaDocument: DocumentDefinition;
  record: Record<string, unknown> | null | undefined;
}

/** What the commands need from the form that owns them. */
export interface RecordCommandHost {
  router: Router;
  http: BaobabHttpService;
  overlay: BbOverlay;
  drafts: DocumentDraftStateService;
  /** The route of a new record of this type. */
  newRecordLink: (documentType: string) => unknown[];
  /** Where deleting a record goes back to. */
  listLink: () => unknown[];
  /** After a record changed on the server, such as an action that ran. */
  reload: () => void;
  /** After a delete of a type that changes what people may see. */
  deleted: (documentType: string) => void;
}

/** `activateFromDesk` reads as "Activate from desk". */
export function actionLabel(action: BaobabDocumentAction): string {
  const words = action.method.replace(/([a-z0-9])([A-Z])/g, '$1 $2').replace(/_/g, ' ').trim().toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** The record menu's commands: new, duplicate, copy, notify, copy link, delete, and the document's own actions. */
export class RecordCommands {
  constructor(private readonly host: RecordCommandHost) {}

  /** Runs a document action; `done` is called when it finished or failed. */
  runAction(target: CommandTarget, action: BaobabDocumentAction, done: () => void): void {
    if (!target.documentName) return;
    this.host.http.callMethod(target.documentType, target.documentName, action.method, {}).subscribe({
      next: result => {
        done();
        const message = typeof (result as Record<string, unknown> | null)?.['message'] === 'string'
          ? String((result as Record<string, unknown>)['message']) : 'Done.';
        this.host.overlay.showSuccess(actionLabel(action), message);
        this.host.reload();
      },
      // The error interceptor has already shown why.
      error: () => done()
    });
  }

  createNew(target: CommandTarget): void {
    this.host.drafts.clearDraft(target.documentType);
    void this.host.router.navigate(this.host.newRecordLink(target.documentType));
  }

  duplicate(target: CommandTarget): void {
    if (!target.record) return;
    this.host.drafts.setCopyDraft(target.documentType, target.record);
    void this.host.router.navigate(this.host.newRecordLink(target.documentType));
  }

  async copy(target: CommandTarget): Promise<void> {
    if (!target.record) return;
    await copyRecord(target.schemaDocument, target.documentType, target.record);
    this.host.overlay.showSuccess('Copied', 'Paste it on any Desk page to fill a new one.');
  }

  copyLink(): void {
    void navigator.clipboard?.writeText(globalThis.location.href);
    this.host.overlay.showSuccess('Link Copied', 'The record link was copied to your clipboard.');
  }

  async notify(frm: VfFormContext | null, target: CommandTarget, external: boolean): Promise<void> {
    if (!frm || !target.documentName) return;
    const title = String(target.record?.['subject'] ?? target.record?.['title'] ?? target.documentName);
    const request = await promptNotify(frm, target.documentType, target.documentName, title, external);
    if (!request) return;
    try {
      await firstValueFrom(this.host.http.sendNotification(request));
      this.host.overlay.showSuccess('Notification sent',
        `Sent to ${request.recipients.length === 1 ? '1 recipient' : request.recipients.length + ' recipients'}.`);
    } catch {
      // The HTTP interceptor already shows why it was refused.
    }
  }

  delete(target: CommandTarget): void {
    const name = target.documentName;
    if (!name) return;
    this.host.overlay.confirm(`Delete ${target.resourceLabel} "${target.record?.['name'] ?? name}"?`).subscribe(confirmed => {
      if (!confirmed) return;
      this.host.http.deleteDocument(target.documentType, name).subscribe({
        next: () => {
          this.host.deleted(target.documentType);
          this.host.overlay.showSuccess('Record Deleted', `${target.resourceLabel} was deleted.`);
          void this.host.router.navigate(this.host.listLink());
        }
      });
    });
  }
}
