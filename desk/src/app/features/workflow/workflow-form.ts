import { firstValueFrom } from 'rxjs';
import { BbOverlay } from '@baobab/ui-angular';
import { DocumentField, VfFormContext } from 'vant-flow';

import { WorkflowAction, WorkflowService, WorkflowStatus } from './workflow.service';

const BUTTON_TYPE: Record<WorkflowAction['decision'], string> = { approve: 'primary', move: 'primary', return: 'secondary', reject: 'danger' };

/** The line above a form in a workflow: where it is, what it waits for, and why the reader can or cannot act. */
export function workflowIntro(status: WorkflowStatus): { text: string; color: 'blue' | 'orange' | 'green' | 'red' | 'gray' } {
  if (status.status === 'Done') {
    const rejected = status.outcome === 'rejected';
    return { text: `${status.state}${status.outcome ? ` (${status.outcome})` : ''}`, color: rejected ? 'red' : 'green' };
  }
  const parts = [status.state];
  if (status.returned) parts.push(`Returned by ${status.returned.by}: "${status.returned.reason}"`);
  const waiting = status.needed.filter(n => n.done < n.need).map(n => `${n.who} ${n.done} of ${n.need}`);
  if (waiting.length) parts.push(`Waiting for ${waiting.join(', ')}`);
  if (status.due) parts.push(`due ${new Date(status.due).toLocaleDateString()}`);
  if (status.why) parts.push(status.why);
  else if (status.help) parts.push(status.help);
  return { text: parts.join(' · '), color: status.returned ? 'orange' : 'blue' };
}

/**
 * Registers the workflow's buttons as native form buttons, replacing the ones it added before. Each returns false so the
 * form's own Save never runs: an action is saved by the server on its own.
 */
export function registerWorkflowButtons(
  frm: VfFormContext, status: WorkflowStatus | null, owned: Set<string>,
  act: (action: WorkflowAction) => Promise<void>
): Set<string> {
  frm.customButtons.update(buttons => buttons.filter(button => !owned.has(button.label)));
  const next = new Set<string>();
  if (!status) { frm.set_intro(null); return next; }
  const intro = workflowIntro(status);
  frm.set_intro(intro.text, intro.color);
  for (const action of status.actions) {
    frm.add_custom_button(action.action, async () => { await act(action); return false; }, BUTTON_TYPE[action.decision] ?? 'secondary', false);
    next.add(action.action);
  }
  return next;
}

/** The reason box for actions that need one, worded with what will happen next. */
export async function askReason(frm: VfFormContext, action: WorkflowAction): Promise<string | null | undefined> {
  if (!action.reason) return null;
  const values = await frm.prompt([
    { id: 'reason', fieldname: 'reason', label: 'Reason', fieldtype: 'Text', mandatory: true, description: action.help ?? undefined } as DocumentField
  ], undefined, action.action);
  const reason = typeof values?.reason === 'string' ? values.reason.trim() : '';
  return reason ? reason : undefined;
}

/**
 * Takes a workflow action from a form button: asks to save first, asks for a reason when the action needs one, then
 * acts. Resolves true when the record moved or was counted, so the form reloads.
 */
export async function actOnWorkflow(frm: VfFormContext, workflows: WorkflowService, overlay: BbOverlay, type: string, name: string,
    action: WorkflowAction, step: string | null, unsaved: boolean): Promise<boolean> {
  if (unsaved) {
    overlay.showInfo('Save first', `Save your changes before you ${action.action.toLowerCase()}.`);
    return false;
  }
  const reason = await askReason(frm, action);
  if (reason === undefined) return false;
  try {
    const result = await firstValueFrom(workflows.act(type, name, action.action, reason, step));
    if (!result.moved) overlay.showInfo(action.action, `Counted. ${result.state} still needs more approvals.`);
    return true;
  } catch {
    return false; // The request interceptor already said why.
  } finally {
    workflows.refreshCount();
  }
}
