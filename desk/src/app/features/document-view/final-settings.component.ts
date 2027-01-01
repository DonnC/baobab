import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

/** Final documents in the form builder's document panel: one switch. */
@Component({
  selector: 'app-final-settings',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="border-t border-border pt-4">
      <label class="flex cursor-pointer items-start justify-between gap-3">
        <span>
          <span class="block text-xs font-medium text-foreground">Submit makes records final</span>
          <span class="mt-0.5 block text-[11px] leading-4 text-muted-foreground">Submitted records are locked. Cancel and
            Amend replace a wrong one.</span>
        </span>
        <input type="checkbox" class="mt-0.5 h-4 w-4 rounded-md border-border accent-emerald-600"
          [checked]="submittable()" (change)="submittableChange.emit($any($event.target).checked)">
      </label>
    </div>
  `
})
export class FinalSettingsComponent {
  readonly submittable = input(false);
  readonly submittableChange = output<boolean>();
}
