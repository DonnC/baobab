import { findReference } from '../../utils/helpers/reference.helper';
import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { catchError, of } from 'rxjs';
import { toSignal } from '@angular/core/rxjs-interop';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { recordPageResource } from '../../data-access/api/page-resource';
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
  private readonly params = toSignal(this.route.paramMap, { requireSync: true });
  private readonly asked = toSignal(this.route.queryParamMap, { requireSync: true });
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
  readonly name=computed(()=>this.params().get('name')??'');
  readonly installation=computed(()=>this.asked().get('scope')==='installation');
  readonly field=computed(()=>this.fields.find(field=>field.key===this.asked().get('field'))?.key??'action');
  readonly query=computed(()=>(this.asked().get('q')??'').slice(0,200));
  readonly outcome=computed(()=>this.outcomes.find(outcome=>outcome===this.asked().get('outcome'))??'');
  readonly category=computed(()=>this.categories.find(category=>category===this.asked().get('category'))??'');
  readonly since=computed(()=>this.day('since'));
  readonly until=computed(()=>this.day('until'));
  readonly page=computed(()=>Math.max(0,Math.min(40000,Math.floor(Number(this.asked().get('page'))||1)-1)));
  readonly pageSize=25;
  readonly listLink=['/',DESK_ROUTE,APP_ROUTE,AUDIT_EVENT];
  readonly defaultLink=['/',DESK_ROUTE,CORE_DOCUMENTS_ROUTE,AUDIT_EVENT];
  readonly defaultFormLink=computed(()=>[...this.defaultLink,this.name()]);
  private readonly access=toSignal(this.audit.access().pipe(catchError(()=>of(null))),{initialValue:null});
  readonly installationAllowed=computed(()=>!!this.access()?.installation);
  readonly replay=computed(()=>!!this.access()?.replay);
  readonly timelineLink=['/',DESK_ROUTE,TIMELINE_ROUTE];
  private readonly data=recordPageResource(this.name,{
    record:name=>this.installation()?this.audit.installationEntryRequest(name):this.api.documentRequest(AUDIT_EVENT,name),
    list:()=>this.installation()?this.audit.installationRequest(this.page()*this.pageSize,this.filters())
      :this.api.listRequest(AUDIT_EVENT,{limit:this.pageSize,offset:this.page()*this.pageSize,orderBy:'occurred_at',order:'desc',fields:AUDIT_SUMMARY_FIELDS,filters:this.filters()})
  },{failure:({status})=>status===403?'You do not have access to this activity.':'Could not load activity. Try refreshing.'});
  readonly rows=this.data.rows;
  readonly record=this.data.record;
  readonly total=this.data.total;
  readonly busy=this.data.busy;
  readonly error=this.data.error;
  readonly updated=this.data.updated;
  refresh() {this.data.reload();}
  private day(key:string) {const value=this.asked().get(key)??'';return /^\d{4}-\d{2}-\d{2}$/.test(value)?value:'';}
  private filters() {
    const filters:Array<[string,string,string]>=[];
    if(this.query().trim())filters.push([this.field(),'=',this.query().trim()]);
    if(this.outcome())filters.push(['outcome','=',this.outcome()]);
    if(this.category())filters.push(['category','=',this.category()]);
    if(this.since())filters.push(['occurred_at','>=',new Date(this.since()+'T00:00:00').toISOString()]);
    if(this.until()) {const end=new Date(this.until()+'T00:00:00');end.setDate(end.getDate()+1);filters.push(['occurred_at','<',end.toISOString()]);}
    return filters;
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
