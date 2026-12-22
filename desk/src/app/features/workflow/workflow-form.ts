import { DocumentField, VfFormContext } from 'vant-flow';

import { WorkflowAction, WorkflowJourney, WorkflowStatus } from './workflow.service';

export const JOURNEY_LABEL = 'Journey';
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
  act: (action: WorkflowAction) => Promise<void>, journey: () => Promise<void>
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
  frm.add_custom_button(JOURNEY_LABEL, async () => { await journey(); return false; }, 'secondary', false);
  next.add(JOURNEY_LABEL);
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

/** The journey in a read-only dialog, one line per step and decision. */
export async function showJourney(frm: VfFormContext, journey: WorkflowJourney): Promise<void> {
  await frm.prompt([
    { id: 'journey', fieldname: 'journey', label: 'Rounds, steps and decisions, newest first', fieldtype: 'Text', default: journeyText(journey) } as DocumentField
  ], undefined, JOURNEY_LABEL, true);
}

/** The record's journey as plain text, round by round, for a read-only dialog. */
export function journeyText(journey: WorkflowJourney): string {
  const lines: string[] = [];
  let round = 0;
  for (const step of journey.steps) {
    if (step.round !== round) { round = step.round; lines.push(`Round ${round}`); }
    const when = new Date(step.entered).toLocaleString();
    lines.push(`  ${step.state} (revision ${step.revision}), from ${when}${step.closed ? '' : ', open'}`);
    for (const decision of step.decisions) {
      lines.push(`    ${decision.by}: ${decision.action}${decision.reason ? `, "${decision.reason}"` : ''} (${new Date(decision.at).toLocaleString()})`);
    }
  }
  if (journey.more) lines.push('Older steps are on the next page.');
  return lines.join('\n') || 'No steps yet.';
}
