import { VfFormContext } from 'vant-flow';

const CHECK = 'Check connection';

/**
 * Registers "Check connection" on AI Settings for administrators, replacing an earlier copy and keeping app-added
 * buttons. It tests the saved settings, so save changes first. It returns false so the generic form Save does not run.
 */
export function registerAssistantFormButtons(frm: VfFormContext, check: boolean, run: () => Promise<void>): void {
  frm.customButtons.update(buttons => buttons.filter(button => button.label !== CHECK));
  if (check) frm.add_custom_button(CHECK, async () => { await run(); return false; }, 'secondary', false);
}
