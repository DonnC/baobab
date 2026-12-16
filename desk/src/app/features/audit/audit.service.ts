import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, of, shareReplay } from 'rxjs';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';

export const AUDIT_EVENT = 'AuditEvent';
export const AUDIT_SUMMARY_FIELDS = ['name','occurred_at','category','action','outcome','actor','actor_kind','reference_type','reference_id','reference_name','request_id'];
@Injectable({providedIn:'root'})
export class AuditService {
  private readonly http = inject(HttpClient);
  private readonly options = {context:silentHttpContext()};
  access() {return this.http.get<{read:boolean;installation:boolean;replay?:boolean}>('/api/audit/access',this.options);}
  private replayAccess: Observable<boolean> | null = null;
  /** Whether to offer timelines; asked for once. */
  replay() {
    return this.replayAccess ??= this.access().pipe(map(access => !!access.replay), catchError(() => of(false)), shareReplay(1));
  }
  installation(offset:number,filters: Array<[string,string,string]> = []) {return this.http.get<BaobabDocument[]>('/api/audit/installation',{...this.options,params:{offset,filters:JSON.stringify(filters)}});}
  installationEntry(name:string) {return this.http.get<BaobabDocument>('/api/audit/installation/'+encodeURIComponent(name),this.options);}
  forDocument(type:string,name:string,offset=0) {return this.http.get<BaobabDocument[]>(`/api/audit/document/${encodeURIComponent(type)}/${encodeURIComponent(name)}`,{...this.options,params:{offset}});}
  versions(type:string,name:string,offset=0) {return this.http.get<BaobabDocument[]>(`/api/audit/document/${encodeURIComponent(type)}/${encodeURIComponent(name)}/versions`,{...this.options,params:{offset}});}
  version(type:string,name:string,version:string) {return this.http.get<BaobabDocument>(`/api/audit/document/${encodeURIComponent(type)}/${encodeURIComponent(name)}/versions/${encodeURIComponent(version)}`,this.options);}

}
