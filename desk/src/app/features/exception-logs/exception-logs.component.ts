import { findReference, issueReference } from '../../utils/helpers/reference.helper';
import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { recordPageResource } from '../../data-access/api/page-resource';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import { Datetime } from '../../shared/ui/datetime/datetime';
import { DiagnosticPanelComponent } from '../../shared/ui/diagnostic-panel/diagnostic-panel.component';
import { EXCEPTION_LOG, EXCEPTION_LEVELS, EXCEPTION_SEARCH_FIELDS, EXCEPTION_SUMMARY_FIELDS } from '../../utils/constants/exception-log.const';
import { APP_ROUTE, CORE_DOCUMENTS_ROUTE, DESK_ROUTE, TRACE_ROUTE } from '../../utils/constants/routes.const';

@Component({
  selector: 'app-exception-logs',
  imports: [RouterLink, DatePipe, IconComponent, StatusBadgeComponent, Datetime, DiagnosticPanelComponent],
  templateUrl: './exception-logs.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {class:'flex min-h-0 flex-1 flex-col overflow-auto'}
})
export class ExceptionLogsComponent {
  private readonly api = inject(BaobabHttpService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly params = toSignal(this.route.paramMap, { requireSync: true });
  private readonly asked = toSignal(this.route.queryParamMap, { requireSync: true });
  readonly levels = EXCEPTION_LEVELS;
  readonly searchFields = EXCEPTION_SEARCH_FIELDS;
  readonly name = computed(() => this.params().get('name') ?? '');
  readonly level = computed(() => this.levels.find(level => level === this.asked().get('level')) ?? '');
  readonly source = computed(() => (this.asked().get('source') ?? '').slice(0,140));
  readonly query = computed(() => (this.asked().get('q') ?? '').slice(0,200));
  readonly field = computed(() => this.searchFields.find(field => field.value === this.asked().get('field'))?.value ?? 'title');
  readonly since = computed(() => /^\d{4}-\d{2}-\d{2}$/.test(this.asked().get('since') ?? '') ? this.asked().get('since')! : '');
  readonly repeated = computed(() => this.asked().get('repeated') === '1');
  readonly page = computed(() => Math.max(0,Math.min(100000,Math.floor(Number(this.asked().get('page')) || 1)-1)));
  readonly pageSize = 25;
  readonly listLink = ['/',DESK_ROUTE,APP_ROUTE,EXCEPTION_LOG];
  readonly defaultLink = ['/',DESK_ROUTE,CORE_DOCUMENTS_ROUTE,EXCEPTION_LOG];
  readonly defaultFormLink = computed(() => [...this.defaultLink,this.name()]);
  recordLink(record: BaobabDocument) {return [...this.listLink,this.text(record,'name')];}
  readonly sources = ['api','job','hook','application'];
  private readonly data = recordPageResource(this.name, {
    record: name => this.api.documentRequest(EXCEPTION_LOG,name),
    list: () => this.api.listRequest(EXCEPTION_LOG,{limit:this.pageSize,offset:this.page()*this.pageSize,orderBy:'last_seen',order:'desc',filters:this.filters(),fields:EXCEPTION_SUMMARY_FIELDS})
  }, {
    keep: true,
    failure: ({status}) => status === 403 ? 'You do not have access to Exception Logs.' : status === 404 ? 'This exception is no longer available.' : 'Could not load exceptions. Try refreshing.'
  });
  readonly rows = this.data.rows;
  readonly record = this.data.record;
  readonly total = this.data.total;
  readonly busy = this.data.busy;
  readonly error = this.data.error;
  readonly updated = this.data.updated;
  refresh() {this.data.reload();}
  private filters(): Array<[string,string,string]> {
    const filters: Array<[string,string,string]> = [];
    if (this.level()) filters.push(['level','=',this.level()]);
    if (this.source().trim()) filters.push(['source','=',this.source().trim()]);
    if (this.query().trim()) filters.push([this.field(),'like',`%${this.query().trim()}%`]);
    if (this.since()) filters.push(['last_seen','>=',new Date(this.since()+'T00:00:00').toISOString()]);
    if (this.repeated()) filters.push(['occurrences','>','1']);
    return filters;
  }
  readonly traceLink = ['/',DESK_ROUTE,TRACE_ROUTE];
  readonly issue = (record: BaobabDocument) => issueReference(record['fingerprint']);
  apply(level: string, source: string, field: string, query: string, since: string, repeated: boolean) {
    const reference = findReference(query);
    if (reference) {void this.router.navigate(this.traceLink,{queryParams:{ref:reference}}); return;}
    void this.router.navigate([], {relativeTo:this.route,queryParams:{level:level||null,source:source.trim()||null,field,q:query.trim()||null,since:since||null,repeated:repeated?'1':null,page:null}});
  }
  changePage(delta: number) {void this.router.navigate([], {relativeTo:this.route,queryParams:{page:this.page()+delta+1},queryParamsHandling:'merge'});}
  text(record: BaobabDocument, key: string): string {return String(record[key] ?? '');}
  occurrences(record: BaobabDocument): number {return Math.max(1,Number(record['occurrences'])||1);}
  tone(level: string): 'danger'|'warning'|'info'|'neutral' {return level === 'FATAL' || level === 'ERROR' ? 'danger' : level === 'WARN' ? 'warning' : level === 'INFO' ? 'info' : 'neutral';}
  reference(record: BaobabDocument): string[] | null {
    const type=this.text(record,'reference_type'),name=this.text(record,'reference_id');
    return type && name ? ['/',DESK_ROUTE,APP_ROUTE,type,name] : null;
  }
}
