import { ChangeDetectionStrategy, Component, ElementRef, HostListener, computed, effect, inject, input, signal, untracked, viewChild } from '@angular/core';
import { DomSanitizer } from '@angular/platform-browser';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { BbIcon } from '@baobab/ui-angular';

import { API_BASE_URL } from '../../utils/constants/api-endpoints.const';
import { PrintRequestsService } from './print-requests.service';

/** A layout offered for a document; a null name is the layout made from the form. */
export interface PrintLayoutOption { name: string | null; title: string; isDefault: boolean; paper: string; orientation: string; }

/**
 * The Print button on a saved record: choose a layout, see the page, then print or download the PDF. The page comes
 * from the server as the person may read the record, and shows in a frame that runs no script. Without the server's
 * PDF module, Print uses the browser's own printing of that page.
 */
@Component({
  selector: 'app-record-print',
  imports: [BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
<div class="relative">
  <button type="button" (click)="toggle()" title="Print this record" aria-haspopup="dialog" [attr.aria-expanded]="open()"
    class="flex h-8 items-center gap-1.5 rounded-md px-2 text-xs font-medium transition-colors hover:bg-accent hover:text-foreground"
    [class.bg-accent]="open()" [class.text-foreground]="open()" [class.text-muted-foreground]="!open()">
    <bb-icon name="printer" [size]="16"></bb-icon><span>Print</span>
  </button>
  @if (open()) {
  <div class="fixed inset-0 z-40 bg-black/30" (click)="close()"></div>
  <section role="dialog" aria-label="Print this record"
    class="fixed inset-x-4 top-12 bottom-6 z-50 mx-auto flex max-w-5xl flex-col rounded-lg border border-border bg-background shadow-xl">
    <header class="flex flex-wrap items-center gap-2 border-b border-border px-4 py-2">
      <h2 class="mr-auto truncate text-sm font-semibold">Print {{ title() || name() }}</h2>
      <label class="flex items-center gap-2 text-xs text-muted-foreground">Layout
        <select class="h-8 rounded-md border border-input bg-background px-2 text-xs text-foreground" [value]="chosen() ?? ''"
          (change)="choose($any($event.target).value)" [disabled]="busy()" aria-label="Layout">
          @for (layout of layouts(); track layout.title) {
          <option [value]="layout.name ?? ''" [selected]="(layout.name ?? '') === (chosen() ?? '')">{{ layout.title }}{{ layout.isDefault ? ' (default)' : '' }}</option>
          }
        </select>
      </label>
      <button type="button" (click)="print()" [disabled]="busy() || !html()"
        class="flex h-8 items-center gap-1.5 rounded-md bg-primary px-3 text-xs font-medium text-primary-foreground disabled:opacity-50">
        <bb-icon name="printer" [size]="14"></bb-icon>Print</button>
      @if (pdfAvailable()) {
      <button type="button" (click)="download()" [disabled]="busy() || !html()"
        class="flex h-8 items-center gap-1.5 rounded-md border border-border px-3 text-xs font-medium hover:bg-accent disabled:opacity-50">
        <bb-icon name="download" [size]="14"></bb-icon>Download PDF</button>
      <button type="button" (click)="sending.set(!sending())" [disabled]="busy() || !html()" [attr.aria-expanded]="sending()"
        title="Email this printout as a PDF"
        class="flex h-8 items-center gap-1.5 rounded-md border border-border px-3 text-xs font-medium hover:bg-accent disabled:opacity-50">
        <bb-icon name="mail" [size]="14"></bb-icon>Send</button>
      }
      <button type="button" (click)="close()" title="Close" aria-label="Close"
        class="flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground">
        <bb-icon name="x" [size]="16"></bb-icon></button>
    </header>
    @if (dirty()) {
    <p class="border-b border-border bg-amber-50 px-4 py-1.5 text-xs text-amber-900 dark:bg-amber-950 dark:text-amber-100">
      This prints the saved record. Save first to include your changes.</p>
    }
    @if (sending()) {
    <form class="grid gap-2 border-b border-border px-4 py-3 text-xs" (submit)="$event.preventDefault(); send()">
      <label class="grid gap-1">To
        <input name="to" class="h-8 rounded-md border border-input bg-background px-2 text-sm" [value]="to()" (input)="to.set($any($event.target).value)"
          placeholder="ann@example.com, role:Accounts" aria-describedby="print-send-to-help" required>
        <span id="print-send-to-help" class="text-muted-foreground">People's emails or role:Name, up to 20, separated by commas. Each gets the PDF as they may see this record.</span>
      </label>
      <label class="grid gap-1">Subject
        <input name="subject" class="h-8 rounded-md border border-input bg-background px-2 text-sm" [value]="subject()" (input)="subject.set($any($event.target).value)"
          placeholder="Leave empty for the usual subject">
      </label>
      <label class="grid gap-1">Message
        <textarea name="message" rows="2" class="rounded-md border border-input bg-background px-2 py-1 text-sm" [value]="message()" (input)="message.set($any($event.target).value)"></textarea>
      </label>
      <div class="flex items-center justify-end gap-2">
        @if (sentNote()) { <span class="mr-auto text-muted-foreground" role="status">{{ sentNote() }}</span> }
        <button type="button" class="h-8 rounded-md px-3 hover:bg-accent" (click)="sending.set(false)">Cancel</button>
        <button type="submit" class="h-8 rounded-md bg-primary px-3 font-medium text-primary-foreground disabled:opacity-50" [disabled]="busy() || !to().trim()">Send</button>
      </div>
    </form>
    }
    @for (note of notes(); track note) { <p class="border-b border-border bg-amber-50 px-4 py-2 text-xs text-amber-900 dark:bg-amber-950 dark:text-amber-200" role="status">{{ note }}</p> }
    @if (error()) { <p class="px-4 py-3 text-sm text-destructive" role="alert">{{ error() }}</p> }
    <div class="min-h-0 flex-1 bg-muted/40 p-3">
      @if (html()) {
      <iframe #frame sandbox="allow-same-origin allow-modals" title="Print preview" [srcdoc]="trustedHtml()"
        class="h-full w-full rounded border border-border bg-white"></iframe>
      } @else if (busy()) { <p class="p-4 text-sm text-muted-foreground">Preparing the page…</p> }
    </div>
  </section>
  }
</div>`
})
export class RecordPrintComponent {
  readonly documentType = input.required<string>();
  readonly name = input.required<string>();
  /** What people call the record (its naming field), shown instead of its id. */
  readonly title = input<string | null>(null);
  /** The form has unsaved changes, which the printout won't include. */
  readonly dirty = input(false);

  private readonly http = inject(HttpClient);
  private readonly frame = viewChild<ElementRef<HTMLIFrameElement>>('frame');

  protected readonly open = signal(false);
  protected readonly layouts = signal<PrintLayoutOption[]>([]);
  protected readonly chosen = signal<string | null>(null);
  protected readonly html = signal('');
  private readonly sanitizer = inject(DomSanitizer);
  /**
   * The server's page as it is: Angular's HTML cleaner would drop its styles. Safe because the server cleans what it
   * prints and the frame runs no script (no allow-scripts in its sandbox).
   */
  protected readonly trustedHtml = computed(() => this.sanitizer.bypassSecurityTrustHtml(this.html()));
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  /** False once the server says it makes no PDFs; Print then uses the browser. */
  protected readonly pdfAvailable = signal(true);

  constructor() {
    effect(() => { this.documentType(); this.name(); untracked(() => this.close()); });
    inject(PrintRequestsService).requested$.pipe(takeUntilDestroyed()).subscribe(() => { if (!this.open()) void this.toggle(); });
  }

  @HostListener('document:keydown.escape')
  protected escape(): void {
    if (this.open()) this.close();
  }

  protected async toggle(): Promise<void> {
    if (this.open()) { this.close(); return; }
    this.open.set(true);
    this.error.set('');
    this.busy.set(true);
    try {
      const layouts = await firstValueFrom(this.http.get<PrintLayoutOption[]>(`${API_BASE_URL}/api/print/${this.path(this.documentType())}/layouts`));
      this.layouts.set(layouts);
      this.chosen.set(layouts.find(layout => layout.isDefault)?.name ?? null);
      await this.preview();
    } catch (failure) {
      this.fail(failure);
    } finally {
      this.busy.set(false);
    }
  }

  protected close(): void {
    this.open.set(false);
    this.html.set('');
    this.sending.set(false);
    this.sentNote.set('');
  }

  protected readonly notes = signal<string[]>([]);
  protected readonly sending = signal(false);
  protected readonly to = signal('');
  protected readonly subject = signal('');
  protected readonly message = signal('');
  protected readonly sentNote = signal('');

  /** Emails the printout with the chosen layout; the server checks who may get it and makes each PDF. */
  protected async send(): Promise<void> {
    const to = this.to().split(/[,;\n]/).map(entry => entry.trim()).filter(Boolean);
    if (!to.length) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await firstValueFrom(this.http.post(`${API_BASE_URL}/api/print/${this.path(this.documentType())}/${this.path(this.name())}/send`,
        { to, subject: this.subject(), message: this.message(), layout: this.chosen() ?? '' }));
      this.sentNote.set(`Sending to ${to.length === 1 ? to[0] : to.length + ' recipients'}.`);
      this.to.set(''); this.subject.set(''); this.message.set('');
    } catch (failure) {
      await this.fail(failure);
    } finally {
      this.busy.set(false);
    }
  }

  protected async choose(value: string): Promise<void> {
    this.chosen.set(value || null);
    this.busy.set(true);
    try { await this.preview(); } catch (failure) { this.fail(failure); } finally { this.busy.set(false); }
  }

  protected async print(): Promise<void> {
    if (!this.pdfAvailable()) { this.frame()?.nativeElement.contentWindow?.print(); return; }
    const pdf = await this.pdf(false);
    if (!pdf) { this.frame()?.nativeElement.contentWindow?.print(); return; }
    const address = URL.createObjectURL(pdf);
    const opened = window.open(address, '_blank');
    if (!opened) this.save(pdf);
    setTimeout(() => URL.revokeObjectURL(address), 60_000);
  }

  protected async download(): Promise<void> {
    const pdf = await this.pdf(true);
    if (pdf) this.save(pdf);
  }

  private async preview(): Promise<void> {
    this.error.set('');
    const page = await firstValueFrom(this.http.get(this.address('html', false), { responseType: 'text' }));
    this.html.set(page);
    // The server marks long printouts with notes in the page's head; they show here, never on paper.
    const doc = new DOMParser().parseFromString(page, 'text/html');
    this.notes.set(Array.from(doc.querySelectorAll('meta[name="baobab-print-note"]')).map(meta => meta.getAttribute('content') ?? '').filter(Boolean));
  }

  /** The PDF, or null when the server makes none (it says so once, and Print falls back to the browser). */
  private async pdf(download: boolean): Promise<Blob | null> {
    this.busy.set(true);
    this.error.set('');
    try {
      return await firstValueFrom(this.http.get(this.address('pdf', download), { responseType: 'blob' }));
    } catch (failure) {
      if (failure instanceof HttpErrorResponse && failure.status === 501) { this.pdfAvailable.set(false); return null; }
      await this.fail(failure);
      return null;
    } finally {
      this.busy.set(false);
    }
  }

  private save(pdf: Blob): void {
    const link = document.createElement('a');
    link.href = URL.createObjectURL(pdf);
    link.download = `${this.documentType()}-${this.name()}.pdf`.replace(/[^A-Za-z0-9._-]+/g, '-');
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 60_000);
  }

  private address(format: 'html' | 'pdf', download: boolean): string {
    const query = new URLSearchParams({ format });
    if (this.chosen()) query.set('layout', this.chosen()!);
    if (download) query.set('download', 'true');
    return `${API_BASE_URL}/api/print/${this.path(this.documentType())}/${this.path(this.name())}?${query}`;
  }

  private path(part: string): string {
    return encodeURIComponent(part);
  }

  private async fail(failure: unknown): Promise<void> {
    let message = 'The record could not be printed.';
    if (failure instanceof HttpErrorResponse) {
      let body = failure.error;
      if (body instanceof Blob) { try { body = JSON.parse(await body.text()); } catch { body = null; } }
      if (typeof body === 'string') { try { body = JSON.parse(body); } catch { body = null; } }
      message = body?.message ?? body?.detail ?? message;
    }
    this.error.set(message);
  }
}
