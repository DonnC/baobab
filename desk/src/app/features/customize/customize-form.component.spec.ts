import type { MockedObject } from "vitest";
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { VfFormCustomization } from 'vant-flow';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabCustomizationView } from '../../data-access/models/baobab-api.models';
import { CustomizeFormComponent } from './customize-form.component';

const hr: VfFormCustomization = {
  owner: 'hr',
  label: 'HR',
  fields: [{ field: { id: 'custom_hr_branch', fieldname: 'custom_hr_branch', fieldtype: 'Data', label: 'Branch' }, placement: { after: 'email' } }]
};

const view = (apps: BaobabCustomizationView['apps']): BaobabCustomizationView => ({
  document_type: 'User',
  vant_schema: {
    name: 'User',
    sections: [{ id: 'account', label: 'Account', columns: [{ id: 'account_main', fields: [
              { id: 'email', fieldname: 'email', fieldtype: 'Data', label: 'Email' }
            ] }] }]
  },
  customizations: [hr],
  apps
});

describe('CustomizeFormComponent', () => {
  let http: MockedObject<BaobabHttpService>;
  let cache: MockedObject<SchemaCacheService>;

  const create = (loaded: BaobabCustomizationView) => {
    http = {
      getCustomizations: vi.fn().mockName("BaobabHttpService.getCustomizations"),
      saveCustomization: vi.fn().mockName("BaobabHttpService.saveCustomization")
    } as unknown as MockedObject<BaobabHttpService>;
    cache = {
      invalidate: vi.fn().mockName("SchemaCacheService.invalidate")
    } as unknown as MockedObject<SchemaCacheService>;
    http.getCustomizations.mockReturnValue(of(loaded));
    TestBed.configureTestingModule({
      imports: [CustomizeFormComponent],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: BaobabHttpService, useValue: http },
        { provide: SchemaCacheService, useValue: cache },
        { provide: ActivatedRoute, useValue: { paramMap: of(convertToParamMap({ documentType: 'User' })) } }
      ]
    });
    const fixture = TestBed.createComponent(CustomizeFormComponent);
    fixture.detectChanges();
    return fixture;
  };

  it('opens the form in customize mode for the first editable app', () => {
    const fixture = create(view([{ app_id: 'hr', label: 'HR', editable: true, field_prefix: 'custom_hr_' }]));
    const host: HTMLElement = fixture.nativeElement;

    expect(http.getCustomizations).toHaveBeenCalledWith('User');
    expect(host.querySelector('[data-vf-customize-banner]')?.textContent).toContain('User');
    expect(host.querySelector('vf-canvas-column .vf-custom-badge')?.textContent?.trim()).toBe('HR');
  });

  it('saves the draft, keeps the saved names and refreshes the cached form', () => {
    const fixture = create(view([{ app_id: 'hr', label: 'HR', editable: true, field_prefix: 'custom_hr_' }]));
    const component = fixture.componentInstance as unknown as {
      draft: {
        set(value: VfFormCustomization): void;
      };
      save(): void;
      saved(): VfFormCustomization | null;
    };
    const draft: VfFormCustomization = { ...hr, fields: [...hr.fields, {
          field: { id: 'custom_hr_grade', fieldname: 'custom_hr_grade', fieldtype: 'Data', label: 'Grade' }, placement: { after: 'custom_hr_branch' }
        }] };
    http.saveCustomization.mockReturnValue(of(draft));

    component.draft.set(draft);
    component.save();

    expect(http.saveCustomization).toHaveBeenCalledWith('User', 'hr', draft);
    expect(component.saved()).toEqual(draft);
    expect(cache.invalidate).toHaveBeenCalledWith('User');
  });

  it('says so when no app in the workspace can keep the fields', () => {
    const fixture = create(view([{ app_id: 'task', label: 'Task', editable: false, field_prefix: 'custom_task_' }]));
    expect(fixture.nativeElement.querySelector('[data-testid="no-customizing-app"]')).not.toBeNull();
    expect(fixture.nativeElement.querySelector('vf-builder')).toBeNull();
  });
});
