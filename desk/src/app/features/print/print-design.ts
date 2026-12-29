import { ChangeDetectionStrategy, Component, Injectable, computed, inject, signal } from '@angular/core';
import { VF_PAGE_BLOCK } from 'vant-flow';
import type { DocumentDefinition, DocumentField, VfBlockWidth, VfPageBlock, VfPageBlockPreset, VfPageBlockType, VfPageDefinition } from 'vant-flow';

/** A Print Layout's design, as the server keeps it: blocks in three zones. */
export type PrintZone = 'header' | 'body' | 'footer';
export type PrintBlock = Record<string, any> & { type: string };
export type PrintDesignJson = Partial<Record<PrintZone, PrintBlock[]>>;

/** A field of the document that a block can print. */
export interface PrintableField {
  fieldname: string;
  label: string;
  kind: 'value' | 'table' | 'image';
  columns: Array<{ fieldname: string; label: string }>;
}

const NEVER = new Set(['Password', 'Button', 'Html']);
const TABLES = new Set(['Table', 'JSONTable', 'ChildTable']);
const IMAGES = new Set(['Attach', 'Signature']);
const WIDTHS: VfBlockWidth[] = ['quarter', 'third', 'half', 'two_thirds', 'three_quarters', 'full'];
/** Kept on the server's block; everything else of the page block lives in its settings. */
const OPERATORS = '= | is\n!= | is not\n> | more than\n>= | at least\n< | less than\n<= | at most\nis set | has a value\nis not set | is empty';

/** The fields a design can use, from the document's form: no passwords, buttons or hidden fields. */
export function printableFields(form: DocumentDefinition | null | undefined): PrintableField[] {
  const found: PrintableField[] = [];
  const sections = [...(form?.steps ?? []).flatMap(step => step.sections ?? []), ...(form?.sections ?? [])];
  for (const section of sections) {
    for (const column of section.columns ?? []) {
      for (const field of column.fields ?? []) {
        if (!field.fieldname || field.hidden || NEVER.has(field.fieldtype) || found.some(item => item.fieldname === field.fieldname)) continue;
        const kind = TABLES.has(field.fieldtype) ? 'table' : IMAGES.has(field.fieldtype) ? 'image' : 'value';
        const columns = (field.table_fields ?? []).filter(cell => cell.fieldtype !== 'Password' && !cell.hidden)
          .map(cell => ({ fieldname: cell.fieldname, label: cell.label || cell.fieldname }));
        found.push({ fieldname: field.fieldname, label: field.label || field.fieldname, kind, columns });
      }
    }
  }
  return found;
}

const setting = (fieldname: string, fieldtype: DocumentField['fieldtype'], label: string, extra: Partial<DocumentField> = {}): DocumentField =>
  ({ id: fieldname, fieldname, fieldtype, label, ...extra });
const options = (fields: PrintableField[]) => fields.map(field => `${field.fieldname} | ${field.label}`).join('\n');

/** The print blocks, with choices from this document's fields. Every block can be aligned and printed only if. */
/** Each field as a block ready to drop: a value prints half width with its label, a table across the page. */
export function fieldPresets(fields: PrintableField[]): VfPageBlockPreset[] {
  return fields.map(field => ({
    label: field.label, group: 'Fields',
    block: field.kind === 'table'
      ? { type: 'table', width: 'full' as VfBlockWidth, settings: { field: field.fieldname, totals: 1, show_label: 1 } }
      : field.kind === 'image'
        ? { type: 'image', width: 'quarter' as VfBlockWidth, settings: { field: field.fieldname, height: 20 } }
        : { type: 'field', width: 'half' as VfBlockWidth, settings: { field: field.fieldname, show_label: 1 } }
  }));
}

export function printBlockTypes(fields: PrintableField[]): VfPageBlockType[] {
  const values = fields.filter(field => field.kind !== 'table');
  const tables = fields.filter(field => field.kind === 'table');
  const images = fields.filter(field => field.kind === 'image');
  const columns = tables.flatMap(table => table.columns.map(column => `${column.fieldname} | ${column.label} (${table.label})`));
  const align = setting('align', 'Select', 'Align', { options: 'left | Left\ncenter | Centre\nright | Right', placeholder: 'Left' });
  const showLabel = setting('show_label', 'Check', 'Print the label', { default: 1 });
  const hideEmpty = setting('hide_empty', 'Check', 'Leave out when empty');
  const boxed = setting('boxed', 'Check', 'In a box');
  const condition = [
    setting('if_field', 'Select', 'Print only if', { options: options(values), placeholder: 'Always' }),
    setting('if_op', 'Select', 'Is', { options: OPERATORS, default: '=', depends_on: 'doc.if_field' }),
    setting('if_value', 'Data', 'Value', { depends_on: "doc.if_field && !['is set', 'is not set'].includes(doc.if_op)" })
  ];
  const card = { component: PrintBlockCard, untitled: true };
  return [
    { ...card, type: 'field', label: 'Field', width: 'half', settings: [
      setting('field', 'Select', 'Field', { options: options(values), mandatory: true }), showLabel, hideEmpty, boxed, align, ...condition] },
    { ...card, type: 'fields', label: 'Fields', width: 'full', settings: [
      setting('fields', 'MultiSelect', 'Fields', { options: options(values), mandatory: true }),
      setting('columns', 'Select', 'Columns', { options: '1\n2\n3', default: '2' }), showLabel, hideEmpty, boxed, ...condition] },
    ...(tables.length ? [{ ...card, type: 'table', label: 'Table', width: 'full' as VfBlockWidth, settings: [
      setting('field', 'Select', 'Table', { options: options(tables), mandatory: true }),
      setting('columns', 'MultiSelect', 'Columns', { options: columns.join('\n'), description: 'Leave empty to print the table\'s own columns.' }),
      setting('totals', 'Check', 'Total row', { default: 1, description: 'For amounts, and columns ticked Total When Printing.' }),
      showLabel, hideEmpty, ...condition] }] : []),
    { ...card, type: 'heading', label: 'Heading', width: 'full', settings: [
      setting('text', 'Data', 'Heading', { mandatory: true, placeholder: 'Invoice {{ document.name }}' }),
      setting('level', 'Select', 'Size', { options: '1 | Large\n2 | Medium\n3 | Small', default: '2' }), align, ...condition] },
    { ...card, type: 'text', label: 'Text', width: 'full', settings: [
      setting('text', 'Text', 'Text', { mandatory: true, description: 'Put a field in double braces, such as {{ customer }}. Also {{ document.title }}, {{ document.name }}, {{ printed.at }} and {{ printed.by }}.' }),
      boxed, align, ...condition] },
    { ...card, type: 'image', label: 'Image', width: 'quarter', settings: [
      setting('field', 'Select', 'Image', { options: options(images), placeholder: 'The logo' }),
      setting('height', 'Int', 'Height (mm)', { default: 20 }), align, ...condition] },
    { ...card, type: 'barcode', label: 'QR code or barcode', width: 'quarter', settings: [
      setting('format', 'Select', 'Kind', { default: 'qr', options: 'qr | QR code\ncode_128 | Barcode (Code 128)\ncode_39 | Barcode (Code 39)\nean_13 | EAN-13 (13 digits)\nean_8 | EAN-8 (8 digits)\nupc_a | UPC-A (12 digits)\nitf | ITF (even digits)\ndata_matrix | Data Matrix\npdf_417 | PDF417' }),
      setting('field', 'Select', 'Holds the field', { options: options(fields.filter(field => field.kind === 'value')), placeholder: 'Or write the text below' }),
      setting('text', 'Data', 'Or holds this text', { placeholder: 'https://example.com/verify/{{ name }}', description: 'Used when no field is chosen. Put a field in double braces, such as {{ name }}.' }),
      setting('size', 'Int', 'Width (mm)', { default: 30 }),
      setting('height', 'Int', 'Bar height (mm)', { default: 15, depends_on: "!['qr','data_matrix'].includes(doc.format)" }),
      setting('show_value', 'Check', 'Print the text under the bars', { depends_on: "!['qr','data_matrix'].includes(doc.format)" }),
      align, ...condition] },
    { ...card, type: 'approvals', label: 'Approvals', width: 'full', settings: [
      setting('history', 'Check', 'Earlier rounds too', { description: 'Off: only the decisions since it was last sent back.' }),
      setting('show_label', 'Check', 'Print the heading', { default: 1 }), hideEmpty, boxed, ...condition] },
    { ...card, type: 'signoff', label: 'Sign-off lines', width: 'full', settings: [
      setting('lines', 'Text', 'Lines', { placeholder: 'Prepared by\nApproved by', description: 'One per line, up to 6, printed side by side.' }),
      setting('date', 'Check', 'A date under each', { default: 1 }), ...condition] },
    { ...card, type: 'html', label: 'HTML', width: 'full', settings: [
      setting('html', 'Code', 'HTML', { mandatory: true, options: 'html', description: 'A template, as in a layout\'s Body: ${doc.customer}, <#list> and the other print helpers.' }),
      ...condition] },
    { ...card, type: 'divider', label: 'Line', width: 'full', settings: [...condition] },
    { ...card, type: 'spacer', label: 'Space', width: 'full', settings: [setting('height', 'Int', 'Height (mm)', { default: 6 })] },
    { ...card, type: 'page_break', label: 'New page', width: 'full', settings: [] },
  ];
}

/** One zone as a page the vant-flow page builder edits. */
export function toPage(zone: PrintZone, blocks: PrintBlock[] = []): VfPageDefinition {
  return {
    name: zone,
    blocks: blocks.map((block, index) => {
      const { type, width, label, print_if, ...rest } = block;
      const settings: Record<string, any> = { ...rest, show_label: label === false ? 0 : 1 };
      if (print_if?.field) Object.assign(settings, { if_field: print_if.field, if_op: print_if.op ?? '=', if_value: print_if.value ?? '' });
      if (settings['columns'] !== undefined && type === 'fields') settings['columns'] = String(settings['columns']);
      if (settings['level'] !== undefined) settings['level'] = String(settings['level']);
      return { id: `${zone}-${index}-${Math.random().toString(36).slice(2, 8)}`, fieldname: `${zone}_${index + 1}`, type,
        width: WIDTHS.includes(width) ? width : undefined, settings } as VfPageBlock;
    })
  };
}

/** The page back as the server's blocks: empty settings left out, numbers as numbers. */
export function fromPage(page: VfPageDefinition): PrintBlock[] {
  return page.blocks.map(block => {
    const { show_label, hide_empty, boxed, history, date, if_field, if_op, if_value, totals, show_value, ...rest } = (block.settings ?? {}) as Record<string, any>;
    const printed: PrintBlock = { type: block.type };
    if (block.width) printed['width'] = block.width;
    for (const [key, value] of Object.entries(rest)) {
      if (value === undefined || value === null || value === '' || (Array.isArray(value) && !value.length)) continue;
      printed[key] = ['level', 'height', 'size'].includes(key) || (key === 'columns' && block.type === 'fields') ? Number(value) : value;
    }
    if (show_label === 0 || show_label === false) printed['label'] = false;
    if (hide_empty) printed['hide_empty'] = true;
    if (boxed) printed['boxed'] = true;
    if (history) printed['history'] = true;
    if (show_value) printed['show_value'] = true;
    if (block.type === 'signoff' && (date === 0 || date === false)) printed['date'] = false;
    if (block.type === 'table' && (totals === 0 || totals === false)) printed['totals'] = false;
    if (if_field) printed['print_if'] = { field: if_field, op: if_op || '=', value: if_value ?? '' };
    return printed;
  });
}

/** The form's field labels, so block cards show "Project Name" rather than `project_name`. Provided by the builder. */
@Injectable()
export class PrintFieldLabels {
  readonly labels = signal(new Map<string, string>());
}


/** What a block looks like on the canvas: what it prints, in a word or two. The real page is in the preview. */
@Component({
  selector: 'bb-print-block-card',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="rounded-md border border-dashed border-border bg-background px-3 py-2 text-sm" [style.text-align]="align()">
      <span class="text-[11px] font-medium uppercase tracking-wide text-muted-foreground">{{ kind() }}</span>
      <div class="truncate text-foreground">{{ summary() }}</div>
      @if (condition()) { <div class="truncate text-[11px] text-muted-foreground">Only if {{ condition() }}</div> }
    </div>`
})
export class PrintBlockCard {
  private readonly host = inject(VF_PAGE_BLOCK);
  private readonly labels = inject(PrintFieldLabels, { optional: true });
  private label(fieldname: string): string {
    return this.labels?.labels().get(fieldname) ?? fieldname;
  }
  private readonly settings = computed(() => (this.host.block().settings ?? {}) as Record<string, any>);
  protected readonly align = computed(() => this.settings()['align'] || 'left');
  protected readonly kind = computed(() => ({
    field: 'Field', fields: 'Fields', table: 'Table', heading: 'Heading', text: 'Text', image: 'Image',
    divider: 'Line', spacer: 'Space', page_break: 'New page', approvals: 'Approvals', signoff: 'Sign-off lines',
    barcode: 'QR code or barcode'
  } as Record<string, string>)[this.host.block().type] ?? this.host.block().type);
  protected readonly summary = computed(() => {
    const s = this.settings();
    switch (this.host.block().type) {
      case 'fields': return (s['fields'] ?? []).map((field: string) => this.label(field)).join(', ') || 'Choose fields';
      case 'heading': case 'text': return s['text'] || 'Write the text';
      case 'image': return s['field'] ? this.label(s['field']) : 'The logo';
      case 'barcode': return `${String(s['format'] || 'qr').replace('_', '-').toUpperCase()} · ${s['field'] ? this.label(s['field']) : s['text'] || 'Choose what it holds'}`;
      case 'spacer': return `${s['height'] ?? 6} mm`;
      case 'divider': return '―――';
      case 'page_break': return 'Starts a new page';
      case 'approvals': return s['history'] ? 'Every decision, all rounds' : 'Who decided, and when';
      case 'html': {
        const text = String(s['html'] || '').replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim();
        return text ? (text.length > 80 ? text.slice(0, 80) + '…' : text) : 'Write the HTML it prints';
      }
      case 'signoff': return String(s['lines'] || 'Signed').split('\n').filter(Boolean).join(' · ');
      default: return s['field'] ? this.label(s['field']) : 'Choose a field';
    }
  });
  protected readonly condition = computed(() => {
    const s = this.settings();
    return s['if_field'] ? `${this.label(s['if_field'])} ${s['if_op'] ?? '='} ${['is set', 'is not set'].includes(s['if_op']) ? '' : s['if_value'] ?? ''}`.trim() : '';
  });
}
