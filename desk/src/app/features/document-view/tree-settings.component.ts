import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';

import { BaobabExtractedFieldContract, BaobabTreeSettings } from '../../data-access/models/baobab-api.models';

const NUMBER_TYPES = ['int', 'float', 'currency'];
const HIDDEN_TYPES = /table|secret|password|attach|signature|html|json|section|column|button/i;

/** The "Show as a tree" settings of a document type, in the form builder's document panel. */
@Component({
  selector: 'app-tree-settings',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="border-t border-border pt-4">
      <label class="flex cursor-pointer items-start justify-between gap-3">
        <span>
          <span class="block text-xs font-medium text-foreground">Show as a tree</span>
          <span class="mt-0.5 block text-[11px] leading-4 text-muted-foreground">Records sit under other records, such as
            branches under regions. Needs a Link field to this document.</span>
        </span>
        <input type="checkbox" class="mt-0.5 h-4 w-4 rounded-md border-border accent-emerald-600"
          [checked]="!!value()" [disabled]="!parentChoices().length" (change)="toggle($any($event.target).checked)">
      </label>
      @if (!parentChoices().length) {
        <p class="mt-1 text-[11px] text-muted-foreground">Add a Link field to {{ documentLabel() }} first, such as "Parent".</p>
      }
      @if (value(); as tree) {
        <div class="mt-3 space-y-2.5">
          <label class="block text-[11px] text-muted-foreground">Sits under (parent field)
            <select class="bb-select mt-1" [value]="tree.parent_field" (change)="set('parent_field', $any($event.target).value)">
              @for (field of parentChoices(); track field.fieldname) { <option [value]="field.fieldname">{{ field.label }}</option> }
            </select>
          </label>
          <label class="block text-[11px] text-muted-foreground">Group field <span class="opacity-70">(only ticked records can have records under them)</span>
            <select class="bb-select mt-1" [value]="tree.group_field ?? ''" (change)="set('group_field', $any($event.target).value)">
              <option value="">Any record</option>
              @for (field of checkChoices(); track field.fieldname) { <option [value]="field.fieldname">{{ field.label }}</option> }
            </select>
          </label>
          <label class="block text-[11px] text-muted-foreground">Order within a level
            <select class="bb-select mt-1" [value]="tree.order_field ?? ''" (change)="set('order_field', $any($event.target).value)">
              <option value="">By title</option>
              @for (field of numberChoices(); track field.fieldname) { <option [value]="field.fieldname">{{ field.label }}</option> }
            </select>
          </label>
          <label class="block text-[11px] text-muted-foreground">Code shown after the title
            <select class="bb-select mt-1" [value]="tree.code_field ?? ''" (change)="set('code_field', $any($event.target).value)">
              <option value="">None</option>
              @for (field of shownChoices(); track field.fieldname) { <option [value]="field.fieldname">{{ field.label }}</option> }
            </select>
          </label>
          <label class="block text-[11px] text-muted-foreground">Tag shown after the title
            <select class="bb-select mt-1" [value]="tree.badge_field ?? ''" (change)="set('badge_field', $any($event.target).value)">
              <option value="">None</option>
              @for (field of shownChoices(); track field.fieldname) { <option [value]="field.fieldname">{{ field.label }}</option> }
            </select>
          </label>
          <fieldset>
            <legend class="text-[11px] text-muted-foreground">Values on the right <span class="opacity-70">(up to 3)</span></legend>
            <div class="mt-1 max-h-32 space-y-1 overflow-y-auto">
              @for (field of shownChoices(); track field.fieldname) {
                <label class="flex items-center gap-2 text-xs text-foreground">
                  <input type="checkbox" class="h-3.5 w-3.5 accent-emerald-600" [checked]="(tree.value_fields ?? []).includes(field.fieldname)"
                    [disabled]="!(tree.value_fields ?? []).includes(field.fieldname) && (tree.value_fields ?? []).length >= 3"
                    (change)="toggleValue(field.fieldname, $any($event.target).checked)">
                  {{ field.label }}
                </label>
              }
            </div>
          </fieldset>
        </div>
      }
    </div>
  `
})
export class TreeSettingsComponent {
  readonly documentType = input.required<string>();
  readonly documentLabel = input('this document');
  readonly fields = input<BaobabExtractedFieldContract[]>([]);
  readonly value = input<BaobabTreeSettings | null>(null);
  readonly valueChange = output<BaobabTreeSettings | null>();

  protected readonly parentChoices = computed(() => this.fields()
    .filter(field => field.fieldtype.toLowerCase() === 'link' && field.options === this.documentType()));
  protected readonly checkChoices = computed(() => this.fields().filter(field => field.fieldtype.toLowerCase() === 'check'));
  protected readonly numberChoices = computed(() => this.fields().filter(field => NUMBER_TYPES.includes(field.fieldtype.toLowerCase())));
  protected readonly shownChoices = computed(() => this.fields()
    .filter(field => field.fieldname && !HIDDEN_TYPES.test(field.fieldtype) && !this.parentChoices().includes(field)));

  protected toggle(on: boolean): void {
    this.valueChange.emit(on ? { parent_field: this.parentChoices()[0].fieldname, value_fields: [] } : null);
  }

  protected set(key: keyof BaobabTreeSettings, value: string): void {
    const current = this.value();
    if (current) this.valueChange.emit({ ...current, [key]: value || null });
  }

  protected toggleValue(fieldname: string, on: boolean): void {
    const current = this.value();
    if (!current) return;
    const values = (current.value_fields ?? []).filter(name => name !== fieldname);
    this.valueChange.emit({ ...current, value_fields: on ? [...values, fieldname].slice(0, 3) : values });
  }
}
