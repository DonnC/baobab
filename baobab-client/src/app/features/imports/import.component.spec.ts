import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { ImportComponent } from './import.component';

describe('Data import', () => {
  function setup() {
    TestBed.configureTestingModule({imports:[ImportComponent], providers:[provideHttpClient(),provideHttpClientTesting(),provideRouter([]),
      {provide:ActivatedRoute,useValue:{snapshot:{paramMap:convertToParamMap({documentType:'Task'})},queryParamMap:of(convertToParamMap({}))}}]});
    const fixture=TestBed.createComponent(ImportComponent),http=TestBed.inject(HttpTestingController);
    http.expectOne('/api/imports/fields?document=Task&mode=Insert').flush([{fieldname:'subject',label:'Subject',required:true,fieldtype:'data'}]);
    http.expectOne('/api/imports?document=Task').flush([]);
    fixture.detectChanges();return {fixture,http};
  }
  it('requires a file and presents a main-record template',async()=>{
    const {fixture,http}=setup();
    await fixture.componentInstance.upload();fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Choose a CSV or XLSX file.');
    expect(fixture.nativeElement.textContent).toContain('Download template');http.verify();fixture.destroy();
  });
  it('requires another check when a ready mapping or clear-empty setting changes',()=>{
    const {fixture,http}=setup(),component=fixture.componentInstance;
    component.run.set({id:'run-1',document_type:'Task',mode:'Update',state:'Ready',file_name:'tasks.csv',total:2,headers:['Subject'],mapping:{Subject:'subject'},clear:[],counts:[]});
    component.mapping.set({Subject:'subject'});fixture.detectChanges();
    const start=()=>[...fixture.nativeElement.querySelectorAll('button')].find((b:any)=>b.textContent.trim()==='Start checked import') as HTMLButtonElement;
    expect(start().disabled).toBeFalse();component.mapping.set({Subject:''});fixture.changeDetectorRef.markForCheck();fixture.detectChanges();expect(start().disabled).toBeTrue();
    component.mapping.set({Subject:'subject'});component.clear.set(['subject']);fixture.changeDetectorRef.markForCheck();fixture.detectChanges();expect(start().disabled).toBeTrue();
    http.verify();fixture.destroy();
  });
  it('sends the reviewed mapping to background preflight',async()=>{
    const {fixture,http}=setup(),component=fixture.componentInstance;
    component.run.set({id:'run-1',document_type:'Task',mode:'Insert',state:'Draft',file_name:'tasks.csv',total:1,headers:['Subject'],mapping:{Subject:'subject'},clear:[],counts:[]});component.mapping.set({Subject:'subject'});
    const pending=component.command('check');const request=http.expectOne('/api/imports/run-1/check');
    expect(request.request.body).toEqual({mapping:{Subject:'subject'},clear:[]});
    request.flush({...component.run(),state:'Checking'});await Promise.resolve();
    http.expectOne('/api/imports/run-1/rows?offset=0').flush([]);await Promise.resolve();await Promise.resolve();
    http.expectOne('/api/imports?document=Task').flush([]);await pending;
    expect(component.run()?.state).toBe('Checking');http.verify();fixture.destroy();
  });
});
