import { VfFormContext } from 'vant-flow';

const LABELS = {generate: 'Generate API key', rotate: 'Rotate API secret', revoke: 'Revoke API access'} as const;

/** Register native Vant buttons while preserving app-added buttons and suppressing ordinary form save. */
export function registerUserApiFormButtons(
  frm: VfFormContext, canManage: boolean, enabled: boolean,
  generate: () => Promise<void>, revoke: () => Promise<void>
): void {
  const owned = new Set<string>(Object.values(LABELS));
  frm.customButtons.update(buttons => buttons.filter(button => !owned.has(button.label)));
  if (!canManage) return;
  frm.add_custom_button(enabled ? LABELS.rotate : LABELS.generate, async () => { await generate(); return false; }, 'secondary');
  if (enabled) frm.add_custom_button(LABELS.revoke, async () => { await revoke(); return false; }, 'danger');
}
