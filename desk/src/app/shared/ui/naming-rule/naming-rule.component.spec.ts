import { TestBed } from '@angular/core/testing';

import { firstSeriesName, namingFields, namingKind, namingProblem, renameNamingFields, toFieldname } from '../../../utils/helpers/naming-rule.helper';
import { NamingRuleComponent } from './naming-rule.component';

describe('Naming rule', () => {
  function open(value: string, fields: { value: string; label: string }[] | null = null) {
    const fixture = TestBed.createComponent(NamingRuleComponent);
    const written: string[] = [];
    fixture.componentInstance.valueChange.subscribe(rule => written.push(rule));
    fixture.componentRef.setInput('value', value);
    fixture.componentRef.setInput('fields', fields);
    fixture.detectChanges();
    return { written, page: fixture.nativeElement as HTMLElement };
  }

  it('reads every rule the server knows', () => {
    expect(['', 'UUID', 'field:email', 'autoincrement', 'TSK-{YYYY}-{#####}'].map(namingKind))
      .toEqual(['random', 'random', 'field', 'number', 'series']);
    expect(firstSeriesName('INV-{branch}-{YY}{MM}{DD}-{###}', new Date('2026-03-09T12:00:00Z'))).toBe('INV-‹branch›-260309-001');
    expect(namingProblem('INV-{YYYY}')).toContain('counter');
    expect(namingProblem('INV-{####')).toContain('Close');
    expect(namingProblem('INV-{####}')).toBe('');
    expect(namingProblem('field:')).toContain('field');
  });

  it('shows an example and writes the rule chosen', () => {
    const { page, written } = open('TSK-{#####}');
    expect(page.textContent).toContain('TSK-00001');
    const select = page.querySelector('select')!;
    expect(select.value).toBe('series');
    select.value = 'number';
    select.dispatchEvent(new Event('change'));
    expect(written).toEqual(['autoincrement']);
  });

  it('offers the fields of the document and keeps one it does not know', () => {
    const { page } = open('field:code', [{ value: 'title', label: 'Title' }]);
    const field = page.querySelectorAll('select')[1];
    expect(field.value).toBe('code');
    expect(field.textContent).toContain('Title');
    expect(page.textContent).toContain('This document has no field code.');
  });

  it('says which field a new document gets', () => {
    expect(open('INV-{Branch Name}-{###}').page.textContent).toContain('Adds the field branch_name');
    expect(namingProblem('field:name')).toContain('another name');
  });

  it('finds and renames the fields a rule uses', () => {
    expect(namingFields('{YYYY}-{branch}-{##}')).toEqual(['branch']);
    expect(renameNamingFields('{YYYY}-{branch}-{##}', () => 'region')).toBe('{YYYY}-{region}-{##}');
    expect(renameNamingFields('field:Project Name', toFieldname)).toBe('field:project_name');
    expect(renameNamingFields('autoincrement', () => 'x')).toBe('autoincrement');
  });
});
