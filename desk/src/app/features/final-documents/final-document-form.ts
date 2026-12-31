import { DocumentField, VfFormContext } from 'vant-flow';

import { DOCSTATUS_CANCELLED, DOCSTATUS_SUBMITTED } from '../../utils/constants/docstatus.const';

export type FinalStep = 'submit' | 'cancel' | 'amend';

/** What a form needs to offer the next step of a final document. */
export interface FinalState {
  docstatus: number;
  reason: string | null;
  /** The copy made from this cancelled record, when there is one. */
  amendedAs: string | null;
  can: { submit: boolean; cancel: boolean; amend: boolean };
}

const LABEL: Record<FinalStep, string> = { submit: 'Submit', cancel: 'Cancel', amend: 'Amend' };
const STYLE: Record<FinalStep, string> = { submit: 'primary', cancel: 'danger', amend: 'primary' };

/** The line above the form: Submitted, or Cancelled with why and its amended copy. */
export function finalIntro(state: FinalState): { text: string; color: 'green' | 'red' } | null {
  if (state.docstatus === DOCSTATUS_SUBMITTED) {
    return { text: 'Submitted. To change it, cancel it and amend a copy.', color: 'green' };
  }
  if (state.docstatus === DOCSTATUS_CANCELLED) {
    const parts = ['Cancelled'];
    if (state.reason) parts.push(`"${state.reason}"`);
    if (state.amendedAs) parts.push(`Amended as ${state.amendedAs}`);
    return { text: parts.join(' · '), color: 'red' };
  }
  return null;
}

/** The one step open on this record, if the person may take it. */
export function nextStep(state: FinalState): FinalStep | null {
  if (state.docstatus === DOCSTATUS_SUBMITTED) return state.can.cancel ? 'cancel' : null;
  if (state.docstatus === DOCSTATUS_CANCELLED) return state.can.amend ? 'amend' : null;
  return state.can.submit ? 'submit' : null;
}

/**
 * Registers Submit, Cancel or Amend as a native form button, replacing the one added before, and the intro line. The
 * button returns false so the form's own Save never runs: the server saves the step itself.
 */
export function registerFinalButtons(frm: VfFormContext, state: FinalState | null, owned: Set<string>,
    act: (step: FinalStep) => Promise<void>): Set<string> {
  frm.customButtons.update(buttons => buttons.filter(button => !owned.has(button.label)));
  const next = new Set<string>();
  if (!state) return next;
  const intro = finalIntro(state);
  if (intro) frm.set_intro(intro.text, intro.color);
  const step = nextStep(state);
  if (step) {
    frm.add_custom_button(LABEL[step], async () => { await act(step); return false; }, STYLE[step], false);
    next.add(LABEL[step]);
  }
  return next;
}

/** Why a record is cancelled; null when the person closes the box. */
export async function askCancelReason(frm: VfFormContext, what: string): Promise<string | null> {
  // Asked as a question, so the dialog's Submit reads as sending the answer, not submitting the record.
  const values = await frm.prompt([
    { id: 'reason', fieldname: 'reason', label: 'Reason', fieldtype: 'Text', mandatory: true } as DocumentField
  ], undefined, `Why is ${what} being cancelled?`);
  const reason = typeof values?.['reason'] === 'string' ? values['reason'].trim() : '';
  return reason || null;
}
