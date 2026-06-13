import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

@Component({
  selector: 'app-document-script-editor',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="rounded-lg border border-slate-200 bg-white shadow-sm">
      <header class="border-b border-slate-100 px-6 py-4">
        <div class="flex items-start justify-between gap-4">
          <div>
            <p class="text-xs font-medium uppercase tracking-wider text-slate-500">Form Script</p>
            <h2 class="mt-1 text-lg font-semibold tracking-tight text-slate-900">Detached client logic</h2>
            <p class="mt-2 max-w-3xl text-sm text-slate-600">
              Author the Baobab form script here. It is saved with this Document definition and injected when the form
              renders at runtime.
            </p>
          </div>

          <div class="text-right text-xs text-slate-500">
            <p>Provider: <span class="font-medium text-slate-900">{{ provider() || 'vant-monaco' }}</span></p>
            <p>Runtime API: <span class="font-medium text-slate-900">{{ runtimeApi() || 'frm' }}</span></p>
            <p>Language: <span class="font-medium text-slate-900">{{ language() || 'javascript' }}</span></p>
          </div>
        </div>
      </header>

      <div class="p-6">
        <label for="form-script-editor" class="mb-1.5 block text-xs font-medium uppercase tracking-wider text-slate-500">
          Script Source
        </label>
        <textarea
          id="form-script-editor"
          spellcheck="false"
          class="min-h-72 w-full rounded-md border border-slate-200 bg-slate-950 px-4 py-3 font-mono text-sm leading-6 text-emerald-300 transition-colors focus:border-emerald-500 focus:outline-none focus:ring-1 focus:ring-emerald-500"
          [value]="script()"
          (input)="onInput($event)"
          placeholder="frm.on('refresh', (value, frm) => {&#10;  frm.set_intro('Ready', 'green');&#10;});"></textarea>

        <div class="mt-3 flex items-center justify-between gap-4 text-xs text-slate-500">
          <p>Leave the editor empty if this Document should not inject a form script.</p>
          <p>{{ previewSupported() ? 'Preview execution is supported.' : 'Preview execution is disabled.' }}</p>
        </div>
      </div>
    </section>
  `
})
export class DocumentScriptEditorComponent {
  readonly script = input('');
  readonly provider = input<string | null>(null);
  readonly runtimeApi = input<string | null>(null);
  readonly language = input<string | null>(null);
  readonly previewSupported = input(false);

  readonly scriptChange = output<string>();

  protected onInput(event: Event): void {
    this.scriptChange.emit((event.target as HTMLTextAreaElement).value);
  }
}
