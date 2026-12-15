import { VfFormContext } from 'vant-flow';

/**
 * What the server offers the notification setup: installed channel types and providers, declared events, document
 * types, and what this user may send. The setup forms read it in their shipped client scripts.
 */
export interface NotificationSetupOptions {
  channel_types: { type: string; label: string; providers: { provider: string; label: string; settings_example: string }[] }[];
  events: { name: string; label: string }[];
  document_types: { name: string; label: string }[];
  can_send: boolean;
  can_send_external: boolean;
}

export const NOTIFICATION_OPTIONS_PATH = '/api/notifications/options';

const SYSTEM = 'system';

/** What the Notify dialog sends: the record, the people, and the wording. */
export interface NotifyRequest {
  document_type: string;
  document: string;
  subject: string;
  text: string;
  channels: string[];
  recipients: (string | { kind: string; value: string })[];
}

/** People from the Notify dialog: emails, or {@code role:Name}, separated by commas or new lines. */
export const parseRecipients = (value: string): NotifyRequest['recipients'] =>
  value.split(/[,;\n]+/).map(entry => entry.trim()).filter(Boolean)
    .map(entry => entry.toLowerCase().startsWith('role:') ? { kind: 'role', value: entry.slice(5).trim() } : entry);

/** Asks who to tell and what to say about a record; null when cancelled. */
export async function promptNotify(frm: VfFormContext, documentType: string, name: string, title: string, external: boolean):
    Promise<NotifyRequest | null> {
  const fields = [
    { id: 'to', fieldname: 'to', label: 'To', fieldtype: 'Data' as const, mandatory: true },
    { id: 'subject', fieldname: 'subject', label: 'Subject', fieldtype: 'Data' as const, mandatory: true, default: title },
    { id: 'message', fieldname: 'message', label: 'Message', fieldtype: 'Text' as const }
  ];
  if (external) fields.push({ id: 'email', fieldname: 'email', label: 'Also email', fieldtype: 'Check' as const } as never);
  const values = await frm.prompt(fields, undefined, 'Notify');
  if (!values) return null;
  const recipients = parseRecipients(String(values['to'] ?? ''));
  if (!recipients.length) return null;
  return {
    document_type: documentType,
    document: name,
    subject: String(values['subject'] ?? title),
    text: String(values['message'] ?? ''),
    channels: values['email'] ? [SYSTEM, 'email'] : [SYSTEM],
    recipients
  };
}
