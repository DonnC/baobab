import { TestBed } from '@angular/core/testing';
import { fakeTime } from '../../../testing/time';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { BackgroundJobsComponent } from './background-jobs.component';

describe('Background Jobs workspace', () => {
  function setup(name = '', query: Record<string,string> = {}) {
    const params = new BehaviorSubject(convertToParamMap(name ? {name} : {}));
    TestBed.configureTestingModule({ imports: [BackgroundJobsComponent], providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
      {provide: ActivatedRoute, useValue: {paramMap: params, queryParamMap: new BehaviorSubject(convertToParamMap(query))}}] });
    const fixture = TestBed.createComponent(BackgroundJobsComponent);
    const http = TestBed.inject(HttpTestingController);
    return {fixture, http, params};
  }
  it('pages and filters on the server and counts statuses independently of the visible page', async () => {
    const {fixture,http} = setup('', {status:'Failed',page:'3',q:'reports'});
    const list = http.expectOne(request => request.params.get('limit') === '25');
    expect(list.request.params.get('offset')).toBe('50');
    expect(JSON.parse(list.request.params.get('filters')!)).toEqual([['status','=','Failed'],['job_class','like','%reports%']]);
    list.flush([{name:'job-51',job_class:'reports',method_name:'generate',status:'Failed',progress:20}],{headers:{'X-Total-Count':'101'}});
    await Promise.resolve();
    const counts = http.match(request => request.params.get('limit') === '1');
    expect(counts.length).toBe(4);
    counts.forEach(request => request.flush([],{headers:{'X-Total-Count':'101'}}));
    await Promise.resolve(); await Promise.resolve(); await Promise.resolve(); fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('51–51 of 101');
    expect(fixture.nativeElement.querySelectorAll('tbody tr').length).toBe(1);
    http.verify(); fixture.destroy();
  });
  it('shows escaped failure details without an editable form or mutation controls', async () => {
    const {fixture,http} = setup('job-failed');
    http.expectOne('/api/document/BackgroundJob/job-failed').flush({name:'job-failed',job_class:'report',method_name:'run',status:'Failed',progress:40,error_log:'<script>alert(1)</script>',arguments_json:'{"records":3000}'});
    await Promise.resolve(); await Promise.resolve(); await Promise.resolve(); fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('<script>alert(1)</script>');
    expect(fixture.nativeElement.textContent).toContain('3,000'.replace(',',''));
    expect(fixture.nativeElement.querySelector('script, form, input')).toBeNull();
    http.verify(); fixture.destroy();
  });
  it('ignores an older response after navigation to another job', async () => {
    const {fixture,http,params} = setup('old');
    const old = http.expectOne('/api/document/BackgroundJob/old');
    params.next(convertToParamMap({name:'new'}));
    http.expectOne('/api/document/BackgroundJob/new').flush({name:'new',job_class:'newHandler',method_name:'run',status:'Completed'});
    old.flush({name:'old',job_class:'oldHandler',method_name:'run',status:'Completed'});
    await Promise.resolve(); await Promise.resolve(); await Promise.resolve();
    expect(fixture.componentInstance.job()?.['name']).toBe('new');
    http.verify(); fixture.destroy();
  });
  it('does not poll job status automatically', fakeTime(async tick => {
    const {fixture,http}=setup('manual');
    http.expectOne('/api/document/BackgroundJob/manual').flush({name:'manual',job_class:'worker',method_name:'run',status:'Running'});
    await tick();fixture.detectChanges();await tick(10000);
    http.expectNone(request=>request.url.startsWith('/api/document/BackgroundJob'));
    expect(fixture.nativeElement.textContent).not.toContain('Auto-refresh');http.verify();fixture.destroy();
  }));
  it('clears stale job details after access is refused', async () => {
    const {fixture,http} = setup('private-job');
    http.expectOne('/api/document/BackgroundJob/private-job').flush({}, {status:403,statusText:'Forbidden'});
    await Promise.resolve(); await Promise.resolve(); await Promise.resolve(); fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('do not have access');
    expect(fixture.componentInstance.job()).toBeNull();
    http.verify(); fixture.destroy();
  });
});
