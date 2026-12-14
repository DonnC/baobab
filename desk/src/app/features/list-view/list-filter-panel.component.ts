import { ChangeDetectionStrategy, Component, effect, inject, input, output, signal } from '@angular/core';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { DOCUMENT_TYPE_API_PREFIX } from '../../utils/constants/api-endpoints.const';
import {
  ListFilter,
  ListFilterField,
  ListFilterOperator,
  isCompleteFilter,
  operatorsFor
} from '../../utils/helpers/list-filter.helper';

export interface LinkChoice {
  id: string;
  title: string;
}

/** Edits a list's filters as rows of field, condition and value; applies them all at once. */
@Component({
  selector: 'app-list-filter-panel',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './list-filter-panel.component.html'
})
export class ListFilterPanelComponent {
  private readonly http = inject(BaobabHttpService);

  readonly fields = input.required<ListFilterField[]>();
  readonly filters = input<ListFilter[]>([]);
  readonly linkChoices = input<Record<string, LinkChoice[]>>({});
  readonly apply = output<ListFilter[]>();
  readonly linkChoicesLoaded = output<{ documentType: string; choices: LinkChoice[] }>();

  protected readonly draft = signal<ListFilter[]>([]);
  protected readonly operatorsFor = operatorsFor;

  constructor() {
    effect(() => {
      const current = this.filters();
      this.draft.set(current.length ? current.map(filter => ({ ...filter })) : [this.blankFilter()]);
    });
    effect(() => this.draft().forEach(filter => this.ensureLinkChoices(this.field(filter.field))));
  }

  protected field(fieldname: string): ListFilterField | undefined {
    return this.fields().find(field => field.fieldname === fieldname);
  }

  protected choicesFor(field: ListFilterField | undefined): LinkChoice[] {
    return field?.linkTo ? this.linkChoices()[field.linkTo] ?? [] : [];
  }

  protected addFilter(): void {
    this.draft.update(current => [...current, this.blankFilter()]);
  }

  protected removeFilter(index: number): void {
    this.draft.update(current => {
      const next = current.filter((_, position) => position !== index);
      return next.length ? next : [this.blankFilter()];
    });
  }

  protected setField(index: number, fieldname: string): void {
    const field = this.field(fieldname);
    const op = field ? operatorsFor(field.kind)[0].op : '=';
    this.replace(index, { field: fieldname, op, value: this.initialValue(field, op) });
  }

  protected setOperator(index: number, op: ListFilterOperator): void {
    const filter = this.draft()[index];
    const field = this.field(filter.field);
    const keepsValue = op !== 'is' && op !== 'in' && filter.op !== 'is' && filter.op !== 'in';
    this.replace(index, { ...filter, op, value: keepsValue ? filter.value : this.initialValue(field, op) });
  }

  protected setValue(index: number, value: string): void {
    this.replace(index, { ...this.draft()[index], value });
  }

  protected toggleChoice(index: number, choice: string): void {
    const filter = this.draft()[index];
    const values = Array.isArray(filter.value) ? filter.value : [];
    this.replace(index, {
      ...filter,
      value: values.includes(choice) ? values.filter(value => value !== choice) : [...values, choice]
    });
  }

  protected isChosen(filter: ListFilter, choice: string): boolean {
    return Array.isArray(filter.value) && filter.value.includes(choice);
  }

  protected textValue(filter: ListFilter): string {
    return Array.isArray(filter.value) ? filter.value.join(', ') : filter.value;
  }

  protected submit(): void {
    this.apply.emit(this.draft().filter(isCompleteFilter));
  }

  protected clear(): void {
    this.apply.emit([]);
  }

  private replace(index: number, filter: ListFilter): void {
    this.draft.update(current => current.map((existing, position) => position === index ? filter : existing));
  }

  private blankFilter(): ListFilter {
    const field = this.fields()[0];
    const op = field ? operatorsFor(field.kind)[0].op : '=';
    return { field: field?.fieldname ?? 'name', op, value: this.initialValue(field, op) };
  }

  private initialValue(field: ListFilterField | undefined, op: ListFilterOperator): string | string[] {
    if (op === 'in') return [];
    if (op === 'is') return 'set';
    if (field?.kind === 'check') return '1';
    return '';
  }

  private readonly requested = new Set<string>();

  private ensureLinkChoices(field: ListFilterField | undefined): void {
    const target = field?.linkTo;
    if (!target || this.requested.has(target) || this.linkChoices()[target]) {
      return;
    }
    this.requested.add(target);
    this.http.getLookupOptions(`${DOCUMENT_TYPE_API_PREFIX}/${encodeURIComponent(target)}/options`, '', 100).subscribe({
      next: response => this.linkChoicesLoaded.emit({
        documentType: target,
        choices: (response.items ?? []).map(item => ({
          id: String(item['id'] ?? ''),
          title: String(item['title'] ?? item['id'] ?? '')
        })).filter(choice => choice.id)
      }),
      error: () => this.linkChoicesLoaded.emit({ documentType: target, choices: [] })
    });
  }
}
