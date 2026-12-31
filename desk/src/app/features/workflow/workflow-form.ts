import { formatDate } from '@angular/common';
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
  if (status.on_behalf_of) parts.push(`You decide for ${status.on_behalf_of}`);
  if (status.returned) parts.push(`Returned by ${status.returned.by}: "${status.returned.reason}"`);
  const waiting = status.needed.filter(n => n.done < n.need).map(n => `${n.who} (${n.done} approved so far)`);
  if (waiting.length) parts.push(`Waiting for ${waiting.join(', ')}`);
  if (status.due) {
    const when = formatDate(status.due, 'd MMM y, HH:mm', 'en-GB');
    parts.push(Date.parse(status.due) < Date.now() && status.status === 'Active' ? `overdue since ${when}` : `due ${when}`);
  }
  // The reason it waits often repeats the line above; say it once.
  if (status.why && !(waiting.length && status.why.startsWith('Waiting for'))) parts.push(status.why);
  else if (status.help) parts.push(status.help);
  return { text: parts.join(' · '), color: status.held ? 'gray' : status.returned ? 'orange' : 'blue' };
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
  for (const label of status.manage ?? []) {
    const action = MANAGE[label];
    if (!action) continue;
    frm.add_custom_button(label, async () => { await act(action); return false; }, 'secondary', false);
    next.add(label);
  }
  return next;
}

/**
 * Tells the form's scripts where the record is: `frm.metadata.workflow_status` holds the status (null outside a
 * workflow) and the `workflow` event runs with it, after the workflow's own buttons are in place.
 */
export function shareWorkflowStatus(frm: VfFormContext, status: WorkflowStatus | null): void {
  if (frm.metadata) frm.metadata.workflow_status = status;
  frm.trigger('workflow', status);
}

/** What people who manage a document's workflows can do to a review step, and Revise on an approved request. */
const MANAGE: Record<string, WorkflowAction> = {
  Hold: { action: 'Hold', decision: 'move', reason: true, manage: true, help: null },
  Release: { action: 'Release', decision: 'move', reason: false, manage: true, help: null },
  Reassign: { action: 'Reassign', decision: 'move', reason: true, manage: true, help: null },
  Revise: { action: 'Revise', decision: 'move', reason: false, manage: true, help: 'Back to the first step for a new approval. The approved version stays in the journey.' }
};

/**
 * The person and reason for a Reassign. On a step with several groups of approvers, also which group the person takes
 * a place in: they count as one of that group, and the others still decide.
 */
async function askReassign(frm: VfFormContext, type: string, name: string): Promise<{ to: string; reason: string; group: number | null } | undefined> {
  const status = frm.metadata?.workflow_status as WorkflowStatus | null | undefined;
  const groups = status?.needed ?? [];
  const toward = groups.length > 1
    ? [{ id: 'group', fieldname: 'group', label: 'Counts toward', fieldtype: 'Select', mandatory: true,
        options: groups.map((group, i) => `${i} | ${group.who}`).join('\n'),
        default: String(Math.max(0, groups.findIndex(group => group.done < group.need))) } as unknown as DocumentField]
    : [];
  const values = await frm.prompt([
    { id: 'to', fieldname: 'to', label: 'Give it to', fieldtype: 'Link', options: 'User', mandatory: true,
      // Only the people this user may give it to: their team for a superior, anyone active for a workflow manager.
      link_config: { data_source: `/api/workflow/${encodeURIComponent(type)}/${encodeURIComponent(name)}/reassign-to`,
        mapping: { id: 'id', title: 'title', description: 'description' },
        method: 'GET', search_param: 'q', limit_param: 'limit', results_path: 'items', cache: true, min_query_length: 0, page_size: 20 } } as unknown as DocumentField,
    ...toward,
    { id: 'reason', fieldname: 'reason', label: 'Reason', fieldtype: 'Text', mandatory: true } as DocumentField
  ], undefined, 'Reassign');
  const to = typeof values?.to === 'string' ? values.to.trim() : '';
  const reason = typeof values?.reason === 'string' ? values.reason.trim() : '';
  const group = groups.length > 1 && values?.group != null && values.group !== '' ? Number(values.group) : null;
  return to && reason ? { to, reason, group } : undefined;
}

/** The reason box for actions that need one. */
export async function askReason(frm: VfFormContext, action: WorkflowAction): Promise<string | null | undefined> {
  if (!action.reason) return null;
  const values = await frm.prompt([
    { id: 'reason', fieldname: 'reason', label: 'Reason', fieldtype: 'Text', mandatory: true } as DocumentField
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
  let to: string | null = null;
  let group: number | null = null;
  let reason: string | null | undefined;
  if (action.action === 'Reassign' && action.manage) {
    const answer = await askReassign(frm, type, name);
    if (!answer) return false;
    ({ to, reason, group } = answer);
  } else {
    reason = await askReason(frm, action);
  }
  if (reason === undefined) return false;
  try {
    const result = await firstValueFrom(workflows.act(type, name, action.action, reason, step, to, group));
    if (action.manage) overlay.showInfo(action.action, result.message ?? 'Done.');
    else if (!result.moved) overlay.showInfo(action.action, `Counted. ${result.state} still needs more approvals.`);
    return true;
  } catch {
    return false; // The request interceptor already said why.
  } finally {
    workflows.refreshCount();
  }
}
