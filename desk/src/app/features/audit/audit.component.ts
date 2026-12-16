import { findReference } from '../../utils/helpers/reference.helper';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { combineLatest, firstValueFrom } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import { Datetime } from '../../shared/ui/datetime/datetime';
import { DiagnosticPanelComponent } from '../../shared/ui/diagnostic-panel/diagnostic-panel.component';
import { AUDIT_EVENT, AUDIT_SUMMARY_FIELDS, AuditService } from './audit.service';
import { APP_ROUTE, CORE_DOCUMENTS_ROUTE, DESK_ROUTE, TIMELINE_ROUTE, TRACE_ROUTE } from '../../utils/constants/routes.const';

@Component({selector:'app-audit',imports:[RouterLink,DatePipe,IconComponent,StatusBadgeComponent,Datetime,DiagnosticPanelComponent],
  templateUrl:'./audit.component.html',changeDetection:ChangeDetectionStrategy.OnPush,host:{class:'flex min-h-0 flex-1 flex-col overflow-auto'}})
export class AuditComponent {
  private readonly api=inject(BaobabHttpService);
  private readonly audit=inject(AuditService);
  private readonly route=inject(ActivatedRoute);
  private readonly router=inject(Router);
  private readonly destroy=inject(DestroyRef);
  readonly fields=[{key:'action',label:'Action'},{key:'actor',label:'Actor'},{key:'reference_type',label:'Document type'},{key:'reference_id',label:'Record ID'},{key:'request_id',label:'Reference'},{key:'operation_id',label:'Operation ID'},{key:'reason_code',label:'Error code'},{key:'instance',label:'Server instance'}];
  readonly shortcuts: Array<{label:string;params:Record<string,string>}> = [
    {label:'All activity',params:{}},
    {label:'Sign-ins',params:{field:'action',q:'auth.login',category:'SECURITY'}},
    {label:'Sign-outs',params:{field:'action',q:'auth.logout',category:'SECURITY'}},
    {label:'Denied',params:{outcome:'DENIED'}},
    {label:'Failed',params:{outcome:'FAILED'}},
    {label:'Record changes',params:{category:'DOCUMENT'}},
    {label:'Jobs',params:{category:'JOB'}}
  ];
  quickFilter(params:Record<string,string>) {
    void this.router.navigate(this.listLink,{queryParams:{...params,scope:this.installation()?'installation':null}});
  }
  readonly outcomes=['COMPLETED','DENIED','FAILED','CHALLENGED'];
  readonly categories=['DOCUMENT','SECURITY','REQUEST','JOB','APPLICATION'];
  readonly field=signal('action');readonly query=signal('');readonly outcome=signal('');readonly category=signal('');
  readonly since=signal('');readonly until=signal('');readonly installation=signal(false);readonly installationAllowed=signal(false);
  readonly name=signal('');readonly page=signal(0);readonly pageSize=25;
  readonly rows=signal<BaobabDocument[]>([]);readonly record=signal<BaobabDocument|null>(null);
  readonly total=signal<number|null>(null);readonly busy=signal(false);readonly error=signal('');readonly updated=signal<Date|null>(null);
  readonly listLink=['/',DESK_ROUTE,APP_ROUTE,AUDIT_EVENT];
  readonly defaultLink=['/',DESK_ROUTE,CORE_DOCUMENTS_ROUTE,AUDIT_EVENT];
  readonly defaultFormLink=computed(()=>[...this.defaultLink,this.name()]);
  readonly replay=signal(false);readonly timelineLink=['/',DESK_ROUTE,TIMELINE_ROUTE];
  private version=0;
  constructor() {
    this.audit.access().pipe(takeUntilDestroyed()).subscribe({next:access=>{this.installationAllowed.set(access.installation);this.replay.set(!!access.replay);},error:()=>this.installationAllowed.set(false)});
    combineLatest([this.route.paramMap,this.route.queryParamMap]).pipe(takeUntilDestroyed(this.destroy)).subscribe(([params,query])=>{
      this.name.set(params.get('name')??'');this.record.set(null);this.rows.set([]);this.installation.set(query.get('scope')==='installation');
      this.field.set(this.fields.some(field=>field.key===query.get('field'))?query.get('field')!:'action');
      this.query.set((query.get('q')??'').slice(0,200));
      this.outcome.set(this.outcomes.includes(query.get('outcome')??'')?query.get('outcome')!:'');
      this.category.set(this.categories.includes(query.get('category')??'')?query.get('category')!:'');
      this.since.set(/^\d{4}-\d{2}-\d{2}$/.test(query.get('since')??'')?query.get('since')!:'');
      this.until.set(/^\d{4}-\d{2}-\d{2}$/.test(query.get('until')??'')?query.get('until')!:'');
      this.page.set(Math.max(0,Math.min(40000,Math.floor(Number(query.get('page'))||1)-1)));void this.refresh();
    });
    this.destroy.onDestroy(()=>++this.version);
  }
  async refresh() {
    const version=++this.version;this.busy.set(true);
    try {
        const filters:Array<[string,string,string]>=[];
        if(this.query().trim())filters.push([this.field(),'=',this.query().trim()]);
        if(this.outcome())filters.push(['outcome','=',this.outcome()]);
        if(this.category())filters.push(['category','=',this.category()]);
        if(this.since())filters.push(['occurred_at','>=',new Date(this.since()+'T00:00:00').toISOString()]);
        if(this.until()) {const end=new Date(this.until()+'T00:00:00');end.setDate(end.getDate()+1);filters.push(['occurred_at','<',end.toISOString()]);}
      if(this.name()) {
        const record=await firstValueFrom(this.installation()?this.audit.installationEntry(this.name()):this.api.getDocument(AUDIT_EVENT,this.name(),true));
        if(version!==this.version)return;this.record.set(record);
      } else if(this.installation()) {
        const rows=await firstValueFrom(this.audit.installation(this.page()*this.pageSize,filters));
        if(version!==this.version)return;this.rows.set(rows);this.total.set(null);
      } else {
        const result=await firstValueFrom(this.api.getListResult(AUDIT_EVENT,{limit:this.pageSize,offset:this.page()*this.pageSize,orderBy:'occurred_at',order:'desc',fields:AUDIT_SUMMARY_FIELDS,filters}));
        if(version!==this.version)return;this.rows.set(result.rows);this.total.set(result.total);
      }
      this.error.set('');this.updated.set(new Date());
    } catch(error:unknown) {
      if(version!==this.version)return;
      this.error.set((error as {status?:number})?.status===403?'You do not have access to this activity.':'Could not load activity. Try refreshing.');
      this.rows.set([]);this.record.set(null);this.total.set(null);this.updated.set(null);
    } finally {if(version===this.version)this.busy.set(false);}
  }
  apply(field:string,query:string,outcome:string,category:string,since:string,until:string) {
    const reference=findReference(query);
    if(reference) {void this.router.navigate(this.traceLink,{queryParams:{ref:reference}});return;}
    void this.router.navigate([],{relativeTo:this.route,queryParams:{scope:this.installation()?'installation':null,field,q:query.trim()||null,outcome:outcome||null,category:category||null,since:since||null,until:until||null}});
  }
  scope(installation:boolean) {void this.router.navigate(this.listLink,{queryParams:installation?{scope:'installation'}:{}});}
  changePage(delta:number) {void this.router.navigate([],{relativeTo:this.route,queryParams:{page:this.page()+delta+1},queryParamsHandling:'merge'});}
  text(row:BaobabDocument,key:string) {return String(row[key]??'');}
  recordLink(row:BaobabDocument) {return [...this.listLink,this.text(row,'name')];}
  target(row:BaobabDocument) {return ['/',DESK_ROUTE,APP_ROUTE,this.text(row,'reference_type'),this.text(row,'reference_id')];}
  /** The hour after this event, for the person behind it. */
  replayFrom(row:BaobabDocument) {
    const from=new Date(this.text(row,'occurred_at'));
    return {person:this.text(row,'initiator')||this.text(row,'actor'),from:from.toISOString(),to:new Date(from.getTime()+3600000).toISOString(),at:this.text(row,'name')};
  }
  readonly traceLink=['/',DESK_ROUTE,TRACE_ROUTE];
  tone(outcome:string):'danger'|'warning'|'success'|'neutral' {return outcome==='FAILED'?'danger':outcome==='DENIED'?'warning':outcome==='COMPLETED'?'success':'neutral';}
}
