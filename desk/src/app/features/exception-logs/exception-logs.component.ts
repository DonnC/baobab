import { findReference, issueReference } from '../../utils/helpers/reference.helper';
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
  private readonly destroy = inject(DestroyRef);
  readonly levels = EXCEPTION_LEVELS;
  readonly searchFields = EXCEPTION_SEARCH_FIELDS;
  readonly rows = signal<BaobabDocument[]>([]);
  readonly record = signal<BaobabDocument | null>(null);
  readonly name = signal('');
  readonly level = signal('');
  readonly source = signal('');
  readonly query = signal('');
  readonly field = signal('title');
  readonly since = signal('');
  readonly repeated = signal(false);
  readonly page = signal(0);
  readonly total = signal<number | null>(null);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly updated = signal<Date | null>(null);
  readonly pageSize = 25;
  readonly listLink = ['/',DESK_ROUTE,APP_ROUTE,EXCEPTION_LOG];
  readonly defaultLink = ['/',DESK_ROUTE,CORE_DOCUMENTS_ROUTE,EXCEPTION_LOG];
  readonly defaultFormLink = computed(() => [...this.defaultLink,this.name()]);
  recordLink(record: BaobabDocument) {return [...this.listLink,this.text(record,'name')];}
  readonly sources = ['api','job','hook','application'];
  private version = 0;

  constructor() {
    combineLatest([this.route.paramMap,this.route.queryParamMap]).pipe(takeUntilDestroyed(this.destroy)).subscribe(([params,query]) => {
      if (this.name() !== (params.get('name') ?? '')) this.record.set(null);
      this.name.set(params.get('name') ?? '');
      this.level.set(this.levels.some(level => level === query.get('level')) ? query.get('level')! : '');
      this.source.set((query.get('source') ?? '').slice(0,140));
      this.query.set((query.get('q') ?? '').slice(0,200));
      this.field.set(this.searchFields.some(field => field.value === query.get('field')) ? query.get('field')! : 'title');
      this.since.set(/^\d{4}-\d{2}-\d{2}$/.test(query.get('since') ?? '') ? query.get('since')! : '');
      this.repeated.set(query.get('repeated') === '1');
      this.page.set(Math.max(0,Math.min(100000,Math.floor(Number(query.get('page')) || 1)-1)));
      void this.refresh();
    });
    this.destroy.onDestroy(() => ++this.version);
  }
  async refresh() {
    const version = ++this.version; this.busy.set(true);
    try {
      if (this.name()) {
        const record = await firstValueFrom(this.api.getDocument(EXCEPTION_LOG,this.name(),true));
        if (version !== this.version) return;
        this.record.set(record);
      } else {
        const filters: Array<[string,string,string]> = [];
        if (this.level()) filters.push(['level','=',this.level()]);
        if (this.source().trim()) filters.push(['source','=',this.source().trim()]);
        if (this.query().trim()) filters.push([this.field(),'like',`%${this.query().trim()}%`]);
        if (this.since()) filters.push(['last_seen','>=',new Date(this.since()+'T00:00:00').toISOString()]);
        if (this.repeated()) filters.push(['occurrences','>','1']);
        const result = await firstValueFrom(this.api.getListResult(EXCEPTION_LOG,{limit:this.pageSize,offset:this.page()*this.pageSize,orderBy:'last_seen',order:'desc',filters,fields:EXCEPTION_SUMMARY_FIELDS}));
        if (version !== this.version) return;
        this.rows.set(result.rows); this.total.set(result.total);
      }
      this.error.set(''); this.updated.set(new Date());
    } catch (error: unknown) {
      if (version !== this.version) return;
      const status = (error as {status?:number})?.status;
      this.error.set(status === 403 ? 'You do not have access to Exception Logs.' : status === 404 ? 'This exception is no longer available.' : 'Could not load exceptions. Try refreshing.');
      this.record.set(null); this.rows.set([]); this.total.set(null); this.updated.set(null);
    } finally {if (version === this.version) this.busy.set(false);}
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
