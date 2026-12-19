import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideVfFlow, DocumentDefinition, VfFormContext } from 'vant-flow';
import { VantWrapperComponent } from './vant-wrapper.component';
import { registerUserApiFormButtons } from '../../users/user-api-form-buttons';

describe('Native Vant User credential buttons', () => {
  it('renders native form buttons and runs a credential command without emitting a document save', async () => {
    TestBed.configureTestingModule({ imports: [VantWrapperComponent], providers: [provideHttpClient(), provideVfFlow()] });
    const fixture = TestBed.createComponent(VantWrapperComponent);
    const generate = vi.fn().mockName('generate').mockResolvedValue(undefined);
    const revoke = vi.fn().mockName('revoke').mockResolvedValue(undefined);
    const save = vi.fn().mockName('formAction');
    let context: VfFormContext | null = null;
    fixture.componentInstance.formReady.subscribe(frm => {
      context = frm;
      frm.add_custom_button('App action', () => false);
      registerUserApiFormButtons(frm, true, false, generate, revoke);
    });
    fixture.componentInstance.formAction.subscribe(save);
    const document: DocumentDefinition = { name: 'User', module: 'core', version: '1', sections: [{ id: 'main', label: 'Profile', columns: [{ id: 'left', fields: [{ id: 'email', fieldname: 'email', label: 'Email', fieldtype: 'Data' }] }] }] };
    fixture.componentRef.setInput('document', document);
    fixture.componentRef.setInput('initialData', { email: 'user@example.org' });
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    const button = [...fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>].find(button => button.textContent?.trim() === 'Generate API key');
    expect(button).toBeTruthy();
    button!.click();
    await fixture.whenStable();
    expect(generate).toHaveBeenCalledTimes(1);
    expect(save).not.toHaveBeenCalled();
    const frm = context as unknown as VfFormContext;
    registerUserApiFormButtons(frm, true, true, generate, revoke);
    fixture.detectChanges();
    expect(frm.customButtons().map(button => button.label)).toEqual(['App action', 'Rotate API secret', 'Revoke API access']);
    registerUserApiFormButtons(frm, false, true, generate, revoke);
    expect(frm.customButtons().map(button => button.label)).toEqual(['App action']);
    fixture.destroy();
  });
});
