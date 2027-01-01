import type { DocumentDefinition } from 'vant-flow';
import { fromPage, printBlockTypes, printableFields, toPage } from './print-design';

describe('print design', () => {
  const form = {
    name: 'Invoice', is_stepper: true, sections: [],
    steps: [{ id: 's1', title: 'Main', sections: [{ id: 'a', columns: [{ id: 'c', fields: [
      { id: 'customer', fieldname: 'customer', fieldtype: 'Data', label: 'Customer' },
      { id: 'pin', fieldname: 'pin', fieldtype: 'Password', label: 'Pin' },
      { id: 'note', fieldname: 'note', fieldtype: 'Data', label: 'Note', hidden: true },
      { id: 'logo', fieldname: 'logo', fieldtype: 'Attach', label: 'Logo' },
      { id: 'items', fieldname: 'items', fieldtype: 'Table', label: 'Items', table_fields: [
        { id: 'item', fieldname: 'item', fieldtype: 'Data', label: 'Item' },
        { id: 'amount', fieldname: 'amount', fieldtype: 'Float', label: 'Amount' }] }] }] }] }]
  } as unknown as DocumentDefinition;

  it('offers every field a printout may show, from every step, and never a password or hidden field', () => {
    const fields = printableFields(form);
    expect(fields.map(field => [field.fieldname, field.kind])).toEqual([['customer', 'value'], ['logo', 'image'], ['items', 'table']]);
    expect(fields[2].columns.map(column => column.fieldname)).toEqual(['item', 'amount']);
    const types = printBlockTypes(fields).map(type => type.type);
    expect(types).toEqual(['field', 'fields', 'table', 'heading', 'text', 'image', 'barcode', 'approvals', 'signoff', 'html', 'divider', 'spacer', 'page_break']);
  });

  it('keeps a design the same through the page builder', () => {
    const blocks = [
      { type: 'field', field: 'customer', width: 'half', align: 'right', label: false, print_if: { field: 'customer', op: 'is set', value: '' } },
      { type: 'fields', fields: ['customer'], columns: 3, hide_empty: true },
      { type: 'table', field: 'items', columns: ['amount'], totals: false },
      { type: 'heading', text: 'Invoice {document.name}', level: 1 },
      { type: 'spacer', height: 10 },
      { type: 'text', text: 'Terms', width: 'two_thirds', boxed: true },
      { type: 'approvals', history: true },
      { type: 'signoff', lines: 'Prepared by\nApproved by', date: false }
    ];
    expect(fromPage(toPage('body', blocks))).toEqual(blocks);
  });

  it('leaves out empty settings and keeps the label unless it is turned off', () => {
    const page = toPage('header', [{ type: 'text', text: 'Hello' }]);
    page.blocks[0].settings = { ...page.blocks[0].settings, align: '', if_field: '' };
    expect(fromPage(page)).toEqual([{ type: 'text', text: 'Hello' }]);
  });
});
