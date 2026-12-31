import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { DomSanitizer } from '@angular/platform-browser';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { BbIcon, BbOverlay } from '@baobab/ui-angular';
import { VF_PAGE_BLOCK_TYPES, VfPageBuilder } from 'vant-flow';
import type { VfPageBlockPreset, VfPageBlockType, VfPageDefinition } from 'vant-flow';
import { firstValueFrom } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { ResizablePanelDirective } from '../../shared/ui/resizable/resizable-panel.directive';
import { API_BASE_URL } from '../../utils/constants/api-endpoints.const';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { PrintDesignJson, PrintFieldLabels, PrintZone, fieldPresets, fromPage, printBlockTypes, printableFields, toPage } from './print-design';

/** The print blocks for this layout's document, read by each zone's page builder when it opens. */
@Injectable()
class PrintBlocks {
  types: VfPageBlockType[] = [];
}

const PREVIEW_SHOWN = 'baobab.print-builder.preview';
const PREVIEW_DELAY = 600;

/**
 * The visual print builder: vant-flow's page builder, offering print blocks, for a Print Layout's header, body and
 * footer, with the server's printout of a real record beside it. Saves only the layout's `design`.
 */
@Component({
  selector: 'bb-print-builder',
  imports: [BbIcon, RouterLink, ResizablePanelDirective, VfPageBuilder],
  providers: [PrintBlocks, PrintFieldLabels, { provide: VF_PAGE_BLOCK_TYPES, useFactory: () => inject(PrintBlocks).types }],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex h-full min-h-0 flex-col', '(window:beforeunload)': 'beforeUnload($event)' },
  template: `
    <header class="flex flex-wrap items-center gap-3 border-b border-border px-4 py-2">
      <a [routerLink]="formLink()" class="text-sm text-muted-foreground hover:text-foreground" title="Back to the Print Layout form">
        <bb-icon name="chevron-left" [size]="14"></bb-icon></a>
      <div class="min-w-0">
        <h1 class="truncate text-sm font-semibold">{{ title() || 'Print layout' }}</h1>
        <p class="truncate text-xs text-muted-foreground">Prints {{ documentType() }}</p>
      </div>
      <span class="ml-auto flex items-center gap-2">
        @if (dirty()) { <span class="text-xs text-muted-foreground">Not saved</span> }
        <button type="button" class="bb-btn px-2" [class.bg-accent]="showPreview()" [attr.aria-pressed]="showPreview()"
          [title]="showPreview() ? 'Hide the preview' : 'Show the preview'" [attr.aria-label]="showPreview() ? 'Hide the preview' : 'Show the preview'"
          (click)="togglePreview()"><bb-icon name="panel-right" [size]="16"></bb-icon></button>
        <button type="button" class="bb-btn" [disabled]="busy()" (click)="startFromForm()" title="Replace the body with the form's sections, fields and tables">Start from the form</button>
        <button type="button" class="bb-btn bb-btn-primary" [disabled]="busy() || !dirty()" (click)="save()">Save</button>
      </span>
    </header>
    @if (error()) { <p class="border-b border-border px-4 py-2 text-sm text-destructive" role="alert">{{ error() }}</p> }
    @if (ready()) {
    <div class="flex min-h-0 flex-1">
      <section class="min-w-0 flex-1 overflow-y-auto p-4" aria-label="Printout">
        @if (fromTemplate()) {
          <div class="mb-3 rounded-md border border-border bg-muted px-3 py-2 text-sm text-foreground" role="note">
            This layout was written as an HTML template. It is in the HTML block below: change it there, or add blocks around it.
          </div>
        }
        @if (count('header') || count('footer')) {
          <p class="mb-3 text-xs text-muted-foreground">This layout also prints its own header or footer, set in its Design on the form, in place of the letterhead's.</p>
        }
        <vf-page-builder [page]="pages().body" [offer]="offered" [pageSettings]="false" [palette]="true" [presets]="presets()"
          (pageChange)="change('body', $event)" />
      </section>
      @if (showPreview()) {
      <aside bbResizablePanel="print-builder-preview" class="relative flex w-[46%] min-w-[320px] flex-col border-l border-border bg-muted/40" aria-label="Preview">
        <div class="flex items-center gap-2 border-b border-border px-3 py-2">
          <span class="text-xs font-medium text-muted-foreground">Preview with</span>
          <select class="bb-select h-8 w-auto text-xs" aria-label="Record to preview" [value]="record()" (change)="record.set($any($event.target).value)">
            @for (option of records(); track option.id) { <option [value]="option.id">{{ option.title }}</option> }
          </select>
          @if (previewing()) { <span class="text-xs text-muted-foreground">Printing…</span> }
        </div>
        <div class="min-h-0 flex-1 p-3">
          @if (html()) {
          <iframe sandbox title="Print preview" [srcdoc]="trustedHtml()" class="h-full w-full rounded border border-border bg-white"></iframe>
          } @else {
          <p class="p-4 text-sm text-muted-foreground">{{ records().length ? 'Preparing the preview…' : 'Save a ' + documentType() + ' record to see the preview.' }}</p>
          }
        </div>
      </aside>
      }
    </div>
    } @else if (!error()) { <p class="p-6 text-sm text-muted-foreground">Opening the builder…</p> }
  `
})
export class PrintBuilderComponent {
  private readonly http = inject(HttpClient);
  private readonly api = inject(BaobabHttpService);
  private readonly schemas = inject(SchemaCacheService);
  private readonly overlay = inject(BbOverlay);
  private readonly blocks = inject(PrintBlocks);
  private readonly fieldLabels = inject(PrintFieldLabels);
  private readonly sanitizer = inject(DomSanitizer);

  protected readonly name = inject(ActivatedRoute).snapshot.paramMap.get('name') ?? '';
  /** The document's fields, ready to drag onto the printout: a value as a Field block, a table as a Table block. */
  protected readonly presets = signal<VfPageBlockPreset[]>([]);
  protected readonly title = signal('');
  protected readonly documentType = signal('');
  protected readonly ready = signal(false);
  /** True when the saved layout prints its body from HTML rather than blocks. */
  protected readonly fromTemplate = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly dirty = signal(false);
  protected readonly pages = signal<Record<PrintZone, VfPageDefinition>>({ header: toPage('header'), body: toPage('body'), footer: toPage('footer') });
  /** The newest records, by title, to preview with. */
  protected readonly records = signal<Array<{ id: string; title: string }>>([]);
  protected readonly record = signal('');
  protected readonly html = signal('');
  protected readonly previewing = signal(false);
  /** Whether the preview sits beside the blocks; remembered on this browser. */
  protected readonly showPreview = signal(localStorage.getItem(PREVIEW_SHOWN) === '1');
  protected readonly trustedHtml = computed(() => this.sanitizer.bypassSecurityTrustHtml(this.html()));
  protected readonly formLink = computed(() => ['/', DESK_ROUTE, APP_ROUTE, 'PrintLayout', this.name]);
  protected offered: string[] = [];
  private layout: Record<string, any> = {};
  private timer?: ReturnType<typeof setTimeout>;

  constructor() {
    void this.load();
    // The preview follows the design and the record chosen, a moment after the last change.
    effect(() => {
      this.pages(); this.record();
      if (!untracked(this.ready)) return;
      clearTimeout(this.timer);
      this.timer = setTimeout(() => void this.preview(), PREVIEW_DELAY);
    });
  }

  protected count(zone: PrintZone): number {
    return this.pages()[zone].blocks.length;
  }

  protected change(zone: PrintZone, page: VfPageDefinition): void {
    this.pages.update(pages => ({ ...pages, [zone]: page }));
    this.dirty.set(true);
  }

  protected async startFromForm(): Promise<void> {
    if (this.count('body') && !(await firstValueFrom(this.overlay.confirm('Replace the body with the form\'s sections?', 'Start from the form')))) return;
    await this.run(async () => {
      const design = await firstValueFrom(this.http.get<PrintDesignJson>(`${API_BASE_URL}/api/print/${encodeURIComponent(this.documentType())}/design-from-form`));
      this.change('body', toPage('body', design.body ?? []));
    });
  }

  protected async save(): Promise<void> {
    await this.run(async () => {
      await firstValueFrom(this.api.updateDocument('PrintLayout', this.name, { design: this.design() }));
      this.dirty.set(false);
    });
  }

  async canLeave(): Promise<boolean> {
    if (!this.dirty()) return true;
    return firstValueFrom(this.overlay.confirm('Leave without saving? Your changes to this layout will be lost.', 'Unsaved changes'));
  }

  protected beforeUnload(event: BeforeUnloadEvent): void {
    if (this.dirty()) event.preventDefault();
  }

  private design(): string {
    const pages = this.pages();
    return JSON.stringify({ header: fromPage(pages.header), body: fromPage(pages.body), footer: fromPage(pages.footer) });
  }

  private async load(): Promise<void> {
    await this.run(async () => {
      this.layout = await firstValueFrom(this.api.getDocument('PrintLayout', this.name)) as Record<string, any>;
      this.title.set(this.layout['title'] ?? '');
      this.documentType.set(this.layout['document_type'] ?? '');
      if (!this.documentType()) throw new Error('Choose the layout\'s Document on its form first.');
      const runtime = await firstValueFrom(this.schemas.getFormRuntime(this.documentType()));
      const printable = printableFields(runtime.vant_schema);
      this.blocks.types = printBlockTypes(printable);
      this.fieldLabels.labels.set(new Map(printable.map(field => [field.fieldname, field.label])));
      this.offered = this.blocks.types.map(type => type.type);
      this.presets.set(fieldPresets(printable));
      const saved = this.parse(this.layout['design']);
      // A layout written as an HTML template opens as one HTML block holding that template, so it can be seen and
      // changed here, and blocks added around it. Saving keeps it; the Body template stays as it was.
      const template = String(this.layout['body'] ?? '').trim();
      this.fromTemplate.set(!!template && !(saved.body ?? []).length);
      const body = this.fromTemplate() ? [{ type: 'html', width: 'full', html: template }] : saved.body;
      this.pages.set({ header: toPage('header', saved.header), body: toPage('body', body), footer: toPage('footer', saved.footer) });
      const newest = await firstValueFrom(this.http.get<{ items?: Array<Record<string, unknown>> }>(
        `${API_BASE_URL}/api/core/document/${encodeURIComponent(this.documentType())}/options`, { params: { q: '', limit: 20 } }));
      this.records.set((newest?.items ?? []).map(item => ({ id: String(item['id'] ?? ''), title: String(item['title'] ?? item['id'] ?? '') }))
        .filter(option => option.id));
      this.record.set(this.records()[0]?.id ?? '');
      this.ready.set(true);
    });
  }

  private parse(design: unknown): PrintDesignJson {
    if (!design) return {};
    try { return (typeof design === 'string' ? JSON.parse(design) : design) as PrintDesignJson; } catch { return {}; }
  }

  protected togglePreview(): void {
    const shown = !this.showPreview();
    this.showPreview.set(shown);
    localStorage.setItem(PREVIEW_SHOWN, shown ? '1' : '0');
    if (shown) void this.preview();
  }

  /** The newest preview asked for; an older one that finishes later is dropped. */
  private previews = 0;

  private async preview(): Promise<void> {
    if (!this.record() || !this.showPreview()) return;
    const asked = ++this.previews;
    this.previewing.set(true);
    try {
      const layout = this.layout;
      const answer = await firstValueFrom(this.http.post<{ html: string }>(`${API_BASE_URL}/api/print/preview`, {
        document_type: this.documentType(), record: this.record(), title: layout['title'] ?? '', paper: layout['paper'] ?? 'A4',
        orientation: layout['orientation'] ?? 'Portrait', margin_mm: layout['margin_mm'] ?? 15, header: layout['header'] ?? '',
        body: layout['body'] ?? '', footer: layout['footer'] ?? '', styles: layout['styles'] ?? '', design: this.design(),
        letterhead: layout['letterhead'] ?? ''
      }));
      if (asked !== this.previews) return;
      this.html.set(answer.html);
      this.error.set('');
    } catch (failure: any) {
      if (asked === this.previews) this.error.set(failure?.error?.detail ?? 'The preview could not be printed.');
    } finally {
      if (asked === this.previews) this.previewing.set(false);
    }
  }

  private async run(work: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try { await work(); } catch (failure: any) {
      this.error.set(failure?.error?.detail ?? failure?.message ?? 'Something went wrong.');
    } finally { this.busy.set(false); }
  }
}
