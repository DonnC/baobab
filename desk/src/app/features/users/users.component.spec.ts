import { TestBed } from '@angular/core/testing';
import { Tick, fakeTime } from '../../../testing/time';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject, of } from 'rxjs';
import { ShellStateService } from '../shell/shell-state.service';
import { UsersComponent } from './users.component';

describe('User management workspace', () => {
  async function setup(tick: Tick, name = '', status: unknown = null) {
    const params = new BehaviorSubject(convertToParamMap(name ? {name} : {}));
    TestBed.configureTestingModule({ imports: [UsersComponent], providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      {provide: ShellStateService, useValue: {status$: of(status)}},
      {provide: ActivatedRoute, useValue: {paramMap: params, queryParamMap: of(convertToParamMap({}))}}] });
    const fixture = TestBed.createComponent(UsersComponent);
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/users/provider').flush({source: 'local',capabilities: ['LOGIN','REGISTER'],canWrite: true,canCreate: true,canSync: true}); await tick();
    return {fixture,http,params};
  }
  it('shows useful identity and API columns without automatic refresh', fakeTime(async tick => {
    const {fixture,http} = await setup(tick);
    http.expectOne(req => req.url === '/api/document/User').flush([{id:'id',name:'alice@example.org',email:'alice@example.org',first_name:'Alice',status:'Active',client_auth_enabled:true}],{headers:{'X-Total-Count':'1'}});await tick();fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Alice');
    expect(fixture.nativeElement.textContent).toContain('API access');
    expect(fixture.nativeElement.textContent).not.toContain('Sync users');
    await tick(60000);http.verify();fixture.destroy();
  }));
  it('names the role of each person', fakeTime(async tick => {
    const {fixture,http} = await setup(tick, '', {security: {documents: {Role: {read: true}}}});
    const role = '2153a634-8452-4553-b0e5-6fc70f2f641a';
    http.expectOne(req => req.url === '/api/document/User').flush([{id:'id',name:'alice@example.org',email:'alice@example.org',primary_role:role}],{headers:{'X-Total-Count':'1'}});await tick();
    const roles = http.expectOne(req => req.url === '/api/document/Role');
    expect(roles.request.params.get('fields')).toBe('id,name');
    expect(roles.request.params.get('filters')).toBe(JSON.stringify([['id','in',[role]]]));
    roles.flush([{id:role,name:'Branch Clerk'}]);await tick();fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Branch Clerk');
    http.verify();fixture.destroy();
  }));
  it('offers shared generation controls only to users with write access', fakeTime(async tick => {
    const {fixture,http} = await setup(tick, 'alice@example.org');
    http.expectOne('/api/document/User/alice%40example.org').flush({id:'id',name:'alice@example.org',email:'alice@example.org',version:1});await tick();fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('app-user-api-credentials')).toBeTruthy();
    expect(fixture.nativeElement.textContent).toContain('Generate API key');
    fixture.componentInstance.provider.set({canManageAuthentication:false,source:'local',capabilities:[],canWrite:false,canCreate:false,canSync:false});fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('Generate API key');
    http.verify();fixture.destroy();
  }));
});
