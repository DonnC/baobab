import { FormValueControl } from '@angular/forms/signals';
import { ChangeDetectionStrategy, Component, computed, input, model } from '@angular/core';

import { NamingKind, firstSeriesName, namingFields, namingKind, namingProblem, toFieldname } from '../../../utils/helpers/naming-rule.helper';

/** Chooses how a document's records are named, and shows a name it would give. */
@Component({
  selector: 'app-naming-rule',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <select class="bb-select w-full" aria-label="Record names" (change)="choose($any($event.target).value)">
      @for (choice of kinds; track choice.kind) {
        <option [value]="choice.kind" [selected]="choice.kind === kind()">{{ choice.label }}</option>
      }
    </select>

    @switch (kind()) {
      @case ('field') {
        @if (fields(); as options) {
          <select class="bb-select mt-2 w-full" aria-label="Field to name records after" (change)="value.set('field:' + $any($event.target).value)">
            @if (!known()) { <option [value]="field()" selected>{{ field() || 'Choose a field' }}</option> }
            @for (option of options; track option.value) {
              <option [value]="option.value" [selected]="option.value === field()">{{ option.label }}</option>
            }
          </select>
        } @else {
          <input type="text" class="bb-input mt-2 font-mono" aria-label="Field to name records after" placeholder="project_name" autocomplete="off"
            [value]="field()" (input)="value.set('field:' + $any($event.target).value.trim())">
        }
      }
      @case ('series') {
        <input type="text" class="bb-input mt-2 font-mono" aria-label="Series pattern" placeholder="INV-{YYYY}-{####}" autocomplete="off"
          [value]="value()" (input)="value.set($any($event.target).value)">
        <div class="mt-2 flex flex-wrap gap-1.5">
          @for (part of parts; track part.token) {
            <button type="button" [title]="part.label" (click)="value.set(value() + part.token)"
              class="rounded-md border border-border px-1.5 py-0.5 text-[11px] text-muted-foreground hover:bg-accent hover:text-foreground">{{ part.label }} <span class="font-mono">{{ part.token }}</span></button>
          }
        </div>
        <p class="mt-2 text-[11px] text-muted-foreground">A field works too, such as <code class="font-mono">{{ '{branch}' }}</code>.</p>
      }
    }

    <p class="mt-2 text-[11px]" aria-live="polite" [class.text-destructive]="problem()" [class.text-muted-foreground]="!problem()">
      @if (problem(); as text) { {{ text }} } @else { Example: <span class="font-mono text-foreground">{{ example() }}</span> }
    </p>
    @if (added(); as names) {
      <p class="mt-1 text-[11px] text-muted-foreground">Adds the field <span class="font-mono text-foreground">{{ names }}</span>.</p>
    }
  `
})
export class NamingRuleComponent implements FormValueControl<string> {
  readonly value = model('');
  /** Fields to choose from, or null for a document not created yet: the fields named here are added to it. */
  readonly fields = input<{ value: string; label: string }[] | null>(null);
  /** The document's name, so a numbered series starts with its own letters (Leave Request → LR-…) instead of a shared prefix. */
  readonly documentName = input('');

  protected readonly kinds: Array<{ kind: NamingKind; label: string; rule: string }> = [
    { kind: 'random', label: 'Random ID', rule: 'UUID' },
    { kind: 'field', label: 'Value of a field', rule: 'field:' },
    { kind: 'series', label: 'Numbered series', rule: 'DOC-{YYYY}-{####}' },
    { kind: 'number', label: 'Number', rule: 'autoincrement' }
  ];
  protected readonly parts = [
    { label: 'Year', token: '{YYYY}' }, { label: 'Month', token: '{MM}' }, { label: 'Day', token: '{DD}' }, { label: 'Counter', token: '{####}' }
  ];

  protected readonly kind = computed(() => namingKind(this.value()));
  protected readonly field = computed(() => this.value().slice('field:'.length).trim());
  protected readonly known = computed(() => (this.fields() ?? []).some(option => option.value === this.field()));
  protected readonly problem = computed(() => namingProblem(this.value(), this.fields()?.map(option => option.value) ?? null));
  protected readonly added = computed(() => this.fields() || this.problem() ? '' : [...new Set(namingFields(this.value()).map(toFieldname))].join(', '));
  protected readonly example = computed(() => {
    switch (this.kind()) {
      case 'field': return `the record's ${this.fields()?.find(option => option.value === this.field())?.label ?? toFieldname(this.field())}`;
      case 'series': return firstSeriesName(this.value());
      case 'number': return '00001';
      default: return '3f8a1c52-9b7e-4d06-a1c4-6e2f90b8d713';
    }
  });

  protected choose(kind: NamingKind): void {
    const rule = this.kinds.find(choice => choice.kind === kind)!.rule;
    this.value.set(kind === 'series' ? rule.replace('DOC-', `${seriesPrefix(this.documentName())}-`) : rule);
  }
}

/** A document's initials for its numbered series: Leave Request → LR, Invoice → INV; DOC when there's no name yet. */
export function seriesPrefix(name: string): string {
  const words = (name ?? '').replace(/([a-z])([A-Z])/g, '$1 $2').split(/[^A-Za-z0-9]+/).filter(Boolean);
  if (words.length === 0) return 'DOC';
  if (words.length === 1) return words[0].slice(0, 3).toUpperCase();
  return words.map(word => word[0]).join('').slice(0, 5).toUpperCase();
}
