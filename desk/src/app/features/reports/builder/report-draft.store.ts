import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import {
  DATES, ReportAsk, ReportColumn, ReportCondition, ReportDraft, ReportField, emptyDraft, fromSaved, newColumnId, parse,
  summarises, toFilters, toQuery
} from './report-model';

/**
 * The report being built, shared by the builder's panes. Each pane reads these signals and calls the edits below, so
 * the panes stay small and never talk to each other. Reads ask the server only for what is shown: the document list,
 * the fields of the chosen document, and a linked document's fields when it is opened.
 */
@Injectable()
export class ReportDraftStore {
  private readonly http = inject(HttpClient);

  readonly saved = signal('');
  readonly title = signal('');
  readonly documentType = signal('');
  readonly documents = signal<Array<{ name: string; label: string }>>([]);
  readonly fields = signal<ReportField[]>([]);
  /** Fields of linked documents, by the Link field that was opened. */
  readonly linked = signal<Record<string, ReportField[]>>({});
  readonly draft = signal<ReportDraft>(emptyDraft());
  readonly dirty = signal(false);
  readonly busy = signal(false);
  readonly error = signal('');
  /** Set when the saved report is SQL or app-made: the builder makes Query reports only. */
  readonly notQuery = signal('');

  readonly columns = computed(() => this.draft().columns);
  readonly summary = computed(() => summarises(this.columns()));
  readonly query = computed(() => toQuery(this.draft(), this.fields()));
  readonly filters = computed(() => toFilters(this.draft().asks));

  async open(name: string): Promise<void> {
    try {
      const types = await firstValueFrom(this.http.get<Array<Record<string, unknown>>>('/api/core/document'));
      this.documents.set((types ?? []).filter(type => !type['child'])
        .map(type => ({ name: String(type['resource_name']), label: String(type['resource_label'] || type['resource_name']) }))
        .sort((a, b) => a.label.localeCompare(b.label)));
      if (!name) return;
      this.saved.set(name);
      const report = await firstValueFrom(this.http.get<Record<string, unknown>>(`/api/document/Report/${encodeURIComponent(name)}`));
      this.title.set(String(report['title'] ?? ''));
      const source = String(report['source'] ?? 'Query') || 'Query';
      if (source !== 'Query') { this.notQuery.set(source); return; }
      await this.useDocument(String(report['document_type'] ?? ''));
      this.draft.set(fromSaved(parse(report['query']), parse(report['filters']), this.fields()));
      this.dirty.set(false);
    } catch (error) {
      this.fail(error, 'The report could not be opened.');
    }
  }

  /** Starts again on another document; the caller confirms first when there are columns. */
  async chooseDocument(type: string): Promise<void> {
    this.draft.set(emptyDraft());
    await this.useDocument(type);
    if (!this.title() && type) this.title.set(this.documents().find(doc => doc.name === type)?.label ?? type);
    this.dirty.set(true);
  }

  /** Opens a Link field's own fields, or closes them. A linked record's Links aren't offered again: one step keeps reports readable. */
  async toggleLinked(field: ReportField): Promise<void> {
    if (this.linked()[field.fieldname]) {
      this.linked.update(open => { const next = { ...open }; delete next[field.fieldname]; return next; });
      return;
    }
    const sub = (await this.fieldsOf(field.options!)).filter(item => item.fieldname !== 'name');
    this.linked.update(open => ({ ...open, [field.fieldname]: sub }));
  }

  field(path: string): ReportField | undefined {
    const [first, second] = path.split('.');
    return second ? this.linked()[first]?.find(field => field.fieldname === second) : this.fields().find(field => field.fieldname === first);
  }

  addColumn(path: string, field: ReportField, parent?: string, at = this.columns().length): void {
    if (this.columns().some(column => column.expression === path && !column.aggregate && !column.part)) return;
    this.insert({ expression: path, label: parent ? `${parent} ${field.label.toLowerCase()}` : field.label, aggregate: '',
      fieldtype: field.fieldtype, part: '', group: true }, at);
  }

  addCount(): void {
    if (this.columns().some(column => column.aggregate === 'count' && !column.expression)) return;
    this.insert({ expression: '', label: 'Records', aggregate: 'count', fieldtype: 'Int', part: '', group: false });
  }

  addFormula(): void {
    this.insert({ expression: '', label: 'Formula', aggregate: '', fieldtype: 'Formula', part: '', group: true });
  }

  editColumn(id: string, change: Partial<ReportColumn>): void {
    this.edit(draft => ({ ...draft, columns: draft.columns.map(column => column.id === id ? { ...column, ...change } : column) }));
  }

  removeColumn(id: string): void {
    this.edit(draft => ({ ...draft, columns: draft.columns.filter(column => column.id !== id),
      order: draft.order?.column === id ? null : draft.order }));
  }

  moveColumn(from: number, to: number): void {
    if (from === to) return;
    this.edit(draft => {
      const columns = [...draft.columns];
      const [moved] = columns.splice(from, 1);
      columns.splice(to, 0, moved);
      return { ...draft, columns };
    });
  }

  setOrder(id: string, descending: boolean): void {
    this.edit(draft => ({ ...draft, order: id ? { column: id, descending } : null }));
  }

  addCondition(): void {
    const first = this.fields().find(field => field.fieldname !== 'name') ?? this.fields()[0];
    if (first) this.edit(draft => ({ ...draft, conditions: [...draft.conditions, { field: first.fieldname, op: '=', value: '' }] }));
  }

  editCondition(index: number, change: Partial<ReportCondition>): void {
    this.edit(draft => ({ ...draft, conditions: draft.conditions.map((condition, i) => {
      if (i !== index) return condition;
      const next = { ...condition, ...change };
      if (change.op === 'is') next.value = 'set';
      if (change.field && change.field !== condition.field) next.value = '';
      return next;
    }) }));
  }

  removeCondition(index: number): void {
    this.edit(draft => ({ ...draft, conditions: draft.conditions.filter((_, i) => i !== index) }));
  }

  addAsk(path: string, field: ReportField, parent?: string): void {
    if (this.draft().asks.some(ask => ask.field === path)) return;
    const range = DATES.includes(field.fieldtype);
    this.edit(draft => ({ ...draft, asks: [...draft.asks, {
      field: path, label: parent ? `${parent} ${field.label.toLowerCase()}` : (range ? `${field.label} from` : field.label),
      operator: range ? '>=' : '=', fieldtype: field.fieldtype, options: field.options ?? '', required: false, default: ''
    }] }));
  }

  editAsk(index: number, change: Partial<ReportAsk>): void {
    this.edit(draft => ({ ...draft, asks: draft.asks.map((ask, i) => i === index ? { ...ask, ...change } : ask) }));
  }

  removeAsk(index: number): void {
    this.edit(draft => ({ ...draft, asks: draft.asks.filter((_, i) => i !== index) }));
  }

  /** Saves the Report record: the same Columns JSON and Filters its form shows. Returns the record's name. */
  async save(): Promise<string> {
    this.busy.set(true);
    this.error.set('');
    const body = {
      title: this.title().trim() || 'Report', source: 'Query', document_type: this.documentType(), enabled: 1,
      query: JSON.stringify(this.query(), null, 2), filters: JSON.stringify(this.filters(), null, 2)
    };
    try {
      if (this.saved()) {
        await firstValueFrom(this.http.put(`/api/document/Report/${encodeURIComponent(this.saved())}`, body));
      } else {
        const created = await firstValueFrom(this.http.post<Record<string, unknown>>('/api/document/Report', body));
        this.saved.set(String(created['name'] ?? ''));
      }
      this.dirty.set(false);
    } catch (error) {
      this.fail(error, 'The report could not be saved.');
    } finally {
      this.busy.set(false);
    }
    return this.saved();
  }

  private insert(column: Omit<ReportColumn, 'id'>, at = this.columns().length): void {
    this.edit(draft => {
      const columns = [...draft.columns];
      columns.splice(at, 0, { ...column, id: newColumnId(draft.columns) });
      return { ...draft, columns };
    });
  }

  private edit(change: (draft: ReportDraft) => ReportDraft): void {
    this.draft.update(change);
    this.dirty.set(true);
  }

  private async useDocument(type: string): Promise<void> {
    this.documentType.set(type);
    this.linked.set({});
    this.fields.set(type ? await this.fieldsOf(type) : []);
  }

  private async fieldsOf(type: string): Promise<ReportField[]> {
    try {
      return await firstValueFrom(this.http.get<ReportField[]>(`/api/reports/fields/${encodeURIComponent(type)}`)) ?? [];
    } catch (error) {
      this.fail(error, `The fields of ${type} could not be read.`);
      return [];
    }
  }

  private fail(error: unknown, fallback: string): void {
    const body = (error as { error?: { detail?: string; message?: string } })?.error;
    this.error.set(body?.detail ?? body?.message ?? fallback);
  }
}
