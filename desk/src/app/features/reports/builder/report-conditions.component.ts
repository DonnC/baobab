import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';
import { BaobabLinkDataSourceService } from '../../document-view/baobab-link-data-source.service';
import { NUMERIC, OPERATORS, ReportField } from './report-model';
import { ReportDraftStore } from './report-draft.store';

const SEARCH_ROWS = 20;

/**
 * Conditions every row meets, always; people opening the report can't change them. A value is chosen the way the
 * field holds it: a Select's options, Yes or No, a linked record found by its title, or typed.
 */
@Component({
  selector: 'bb-report-conditions',
  imports: [BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'block' },
  templateUrl: './report-conditions.component.html'
})
export class ReportConditionsComponent {
  protected readonly store = inject(ReportDraftStore);
  private readonly links = inject(BaobabLinkDataSourceService);
  protected readonly operators = OPERATORS;

  /** The operators, with one the builder doesn't list kept so a saved condition isn't changed by opening it. */
  protected operatorsFor(op: string): Array<{ value: string; label: string }> {
    return OPERATORS.some(known => known.value === op) ? OPERATORS : [...OPERATORS, { value: op, label: op }];
  }
  protected readonly open = signal(-1);
  protected readonly options = signal<Array<{ id: string; title: string; name?: string }>>([]);
  /** Titles of picked records by condition; the condition itself keeps the id. */
  private readonly titles = signal<Record<number, string>>({});
  /** What is being typed in a Link condition, until a record is picked. */
  private readonly typing = signal<{ index: number; text: string } | null>(null);
  private timer: ReturnType<typeof setTimeout> | undefined;

  protected fieldOf(name: string): ReportField | undefined {
    return this.store.fields().find(field => field.fieldname === name);
  }

  protected choices(options: string | null | undefined): string[] {
    return String(options ?? '').split('\n').map(choice => choice.trim()).filter(Boolean);
  }

  /** A date can also be a day relative to today, such as @today or @today-30, typed as text. */
  protected inputType(fieldtype: string | undefined, value = ''): string {
    if (value.startsWith('@')) return 'text';
    return fieldtype === 'Date' ? 'date' : fieldtype === 'Datetime' ? 'datetime-local' : NUMERIC.includes(fieldtype ?? '') ? 'number' : 'text';
  }

  protected title(index: number): string {
    const typed = this.typing();
    if (typed?.index === index) return typed.text;
    return this.titles()[index] ?? this.store.draft().conditions[index]?.value ?? '';
  }

  protected search(index: number, text: string): void {
    const target = this.fieldOf(this.store.draft().conditions[index]?.field ?? '')?.options;
    if (!target) return;
    this.open.set(index);
    this.typing.set({ index, text });
    clearTimeout(this.timer);
    this.timer = setTimeout(async () => {
      const found = await this.links.findRecords(target, text, SEARCH_ROWS).catch(() => []);
      this.options.set(found.map(record => ({ id: record.id, title: record.title || record.name, name: record.name })));
    }, 200);
  }

  protected pick(index: number, option: { id: string; title: string }): void {
    this.titles.update(titles => ({ ...titles, [index]: option.title }));
    this.typing.set(null);
    this.open.set(-1);
    this.store.editCondition(index, { value: option.id });
  }

  /** Leaving without picking keeps the condition as it was. */
  protected close(index: number): void {
    if (this.open() === index) this.open.set(-1);
    if (this.typing()?.index === index) this.typing.set(null);
  }

  protected changeField(index: number, field: string): void {
    this.titles.update(titles => { const { [index]: _old, ...rest } = titles; return rest; });
    this.store.editCondition(index, { field });
  }

  protected remove(index: number): void {
    this.titles.set({});
    this.store.removeCondition(index);
  }
}
