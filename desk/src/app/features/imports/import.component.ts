import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal, computed, effect } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { filter, firstValueFrom, timer } from 'rxjs';
import { PROGRESS_CATEGORY, RealtimeService } from '../../core/realtime/realtime.service';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { BbOverlay } from '@baobab/ui-angular';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';

interface Field { fieldname: string; label: string; required: boolean; fieldtype: string; options?: string; default?: unknown; }
interface Run { id: string; document_type: string; mode: string; state: string; file_name: string; job_name?: string; total: number; error_message?: string; headers: string[]; mapping: Record<string,string>; clear: string[]; counts: {state:string;count:number}[]; }
interface Row { row_number: number; state: string; error_message?: string; result_name?: string; cells: string[]; }

@Component({
  selector: 'app-import',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './import.component.html',
  host: {class: 'flex min-h-0 flex-1 flex-col overflow-auto'}
})
export class ImportComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly overlay = inject(BbOverlay);
  private readonly realtime = inject(RealtimeService);
  private readonly notifiedErrors = new Set<string>();
  readonly document = this.route.snapshot.paramMap.get('documentType')!;
  readonly mode = signal('Insert');
  readonly run = signal<Run|null>(null);
  readonly history = signal<Run[]>([]);
  readonly fields = signal<Field[]>([]);
  readonly rows = signal<Row[]>([]);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly offset = signal(0);
  readonly editable = computed(() => ['Draft','Ready'].includes(this.run()?.state ?? ''));
  readonly active = computed(() => ['Uploaded','Checking','Running'].includes(this.run()?.state ?? ''));
  readonly processed = computed(() => (this.run()?.counts ?? []).filter(c => ['Success','Error'].includes(c.state)).reduce((sum,c) => sum+Number(c.count),0));
  readonly mapping = signal<Record<string,string>>({});
  readonly clear = signal<string[]>([]);
  file: File|null = null;
  readonly selectedFileName = signal('');
  readonly dragging = signal(false);
  readonly hasErrors = computed(() => Boolean(this.run()?.error_message) || (this.run()?.counts ?? []).some(count => ['Invalid','Error'].includes(count.state) && Number(count.count) > 0));
  readonly previewOnly = computed(() => ['Draft','Ready','Checking'].includes(this.run()?.state ?? '') && !this.hasErrors());
  private refreshing = false;

  constructor() {
    effect(() => {
      const run = this.run();
      if (!run) return;
      if (!this.hasErrors()) { this.notifiedErrors.delete(run.id); return; }
      if (['Uploaded','Checking','Running'].includes(run.state) || this.notifiedErrors.has(run.id)) return;
      this.notifiedErrors.add(run.id);
      this.overlay.showError('Import needs attention', run.error_message ?? 'Some rows could not be imported. Download the error report to see what needs correcting.');
    });
    this.refreshFields();
    this.refreshHistory();
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      const id = params.get('run');
      if (id && id !== this.run()?.id) void this.open(id);
      if (!id) this.run.set(null);
    });
    // The import job says how far it has got over the WebSocket; refresh when it does. A slow check covers a lost
    // connection, or an import started by someone else.
    this.realtime.documentEvents$.pipe(
      filter(message => message.category === PROGRESS_CATEGORY && message.payload?.['key'] === 'import:' + this.run()?.id),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(() => { if (!this.refreshing) void this.refresh(); });
    timer(10000,10000).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      if(this.active() && !this.refreshing) void this.refresh();
    });
  }
  async refreshFields() {
    try { this.fields.set(await firstValueFrom(this.http.get<Field[]>('/api/imports/fields',{params:{document:this.document,mode:this.mode()}}))); }
    catch { this.error.set('You do not have access to import this document.'); }
  }
  async refreshHistory() {
    try { this.history.set(await firstValueFrom(this.http.get<Run[]>('/api/imports',{params:{document:this.document}}))); }
    catch { this.error.set('Could not load imports.'); }
  }
  selectFile(event: Event) {
    const file = (event.target as HTMLInputElement).files?.item(0);
    if (file) this.useFile(file);
  }
  dragOver(event: DragEvent) { event.preventDefault(); this.dragging.set(true); }
  dropFile(event: DragEvent) {
    event.preventDefault(); this.dragging.set(false);
    const files = event.dataTransfer?.files;
    if (!files || files.length !== 1) { this.showError('Drop one CSV or XLSX file.'); return; }
    this.useFile(files[0]);
  }
  private useFile(file: File) {
    this.file = null; this.selectedFileName.set('');
    if (!/\.(csv|xlsx)$/i.test(file.name)) { this.showError('Choose a CSV or XLSX file.'); return; }
    if (!file.size || file.size > 5 * 1024 * 1024) { this.showError('Choose a non-empty file up to 5 MiB.'); return; }
    this.file = file; this.selectedFileName.set(file.name); this.error.set('');
  }
  async upload() {
    if(!this.file) {this.showError('Choose a CSV or XLSX file.'); return;}
    await this.act(async () => {
      const body = new FormData();body.append('file',this.file!);body.append('document',this.document);body.append('mode',this.mode());
      const run = await firstValueFrom(this.http.post<Run>('/api/imports',body,{context:silentHttpContext()}));
      await this.router.navigate([], {relativeTo:this.route,queryParams:{run:run.id}});
      await this.refreshHistory();
    });
  }
  async open(id: string) {
    await this.act(async () => {
      const run = await firstValueFrom(this.http.get<Run>('/api/imports/'+encodeURIComponent(id)));
      if(run.document_type !== this.document) throw new Error('Import belongs to another document.');
      this.run.set(run);this.mode.set(run.mode);this.mapping.set({...run.mapping});this.clear.set([...run.clear]);this.offset.set(0);
      await this.refreshFields();await this.loadRows();
    });
  }
  async refresh() {
    const id=this.run()?.id;if(!id)return;this.refreshing=true;
    try {
      const previousRun = this.run()!;
      const previous = previousRun.state;
      const run=await firstValueFrom(this.http.get<Run>('/api/imports/'+encodeURIComponent(id)));
      if(this.run()?.id !== id)return;
      this.run.set(run);
      if(previous==='Uploaded' && run.state==='Draft') {this.mapping.set({...run.mapping});this.clear.set([...run.clear]);}
      const changed = previous !== run.state || previousRun.total !== run.total || JSON.stringify(previousRun.counts) !== JSON.stringify(run.counts);
      const finishedPage = previous === 'Running' && run.state === 'Running' && this.rows().length > 0 && this.rows().every(row => ['Success','Error'].includes(row.state));
      if (changed && !finishedPage) await this.loadRows();
      if(!this.active()) await this.refreshHistory();
    } catch {this.error.set('Could not refresh import progress.');}
    finally {this.refreshing=false;}
  }
  async loadRows() {
    const run=this.run();if(!run)return;
    this.rows.set(await firstValueFrom(this.http.get<Row[]>('/api/imports/'+encodeURIComponent(run.id)+'/rows',{params:{offset:this.offset(),limit:this.previewOnly()?3:50}})));
  }
  async page(change:number) {this.offset.update(n=>Math.max(0,n+change));await this.act(()=>this.loadRows());}
  setClear(field:string, checked:boolean) {this.clear.update(fields=>checked?[...new Set([...fields,field])]:fields.filter(f=>f!==field));}
  updateMapping(header:string,field:string) {this.mapping.update(mapping=>({...mapping,[header]:field}));}
  mappingChanged() {return JSON.stringify(this.mapping())!==JSON.stringify(this.run()?.mapping) || JSON.stringify(this.clear())!==JSON.stringify(this.run()?.clear);}
  mappedFields() {return this.fields().filter(f=>f.fieldname!=='_target' && Object.values(this.mapping()).includes(f.fieldname));}
  async command(action: string) {
    await this.act(async () => {
      const body=action==='check'?{mapping:this.mapping(),clear:this.clear().filter(f=>Object.values(this.mapping()).includes(f))}:{};
      this.run.set(await firstValueFrom(this.http.post<Run>('/api/imports/'+encodeURIComponent(this.run()!.id)+'/'+action,body,{context:silentHttpContext()})));
      await this.loadRows();await this.refreshHistory();
    });
  }
  async download(kind:'template'|'errors') {
    await this.act(async () => {
      const url=kind==='template'?'/api/imports/template':'/api/imports/'+encodeURIComponent(this.run()!.id)+'/errors';
      const blob=await firstValueFrom(this.http.get(url,{responseType:'blob',params:kind==='template'?{document:this.document,mode:this.mode()}:{}}));
      const object=URL.createObjectURL(blob),a=document.createElement('a');a.href=object;a.download=kind==='template'?this.document+'-template.csv':'import-errors.csv';a.click();URL.revokeObjectURL(object);
    });
  }
  private showError(message: string) {
    this.error.set(message);
    this.overlay.showError('Import needs attention', message);
  }
  private async act(work:()=>Promise<void>) {
    this.busy.set(true);this.error.set('');
    try {await work();} catch(e:any) {this.showError(e?.error?.detail ?? e?.message ?? 'Could not complete this operation.');}
    finally {this.busy.set(false);}
  }
}
