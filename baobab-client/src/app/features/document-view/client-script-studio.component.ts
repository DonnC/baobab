import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { catchError, map, of, switchMap } from 'rxjs';
import { EditorComponent } from 'ngx-monaco-editor-v2';

import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { CLIENT_SCRIPT_API_SNIPPETS } from '../../utils/constants/client-script-api.const';
import { VantWrapperComponent } from './vant-wrapper/vant-wrapper.component';

declare const monaco: {
  languages: {
    registerCompletionItemProvider: (language: string, provider: unknown) => { dispose: () => void };
    CompletionItemKind: Record<string, number>;
    CompletionItemInsertTextRule?: Record<string, number>;
    typescript?: {
      javascriptDefaults?: {
        setDiagnosticsOptions?: (options: Record<string, unknown>) => void;
        setEagerModelSync?: (enabled: boolean) => void;
        setCompilerOptions?: (options: Record<string, unknown>) => void;
        addExtraLib: (content: string, filePath?: string) => { dispose: () => void };
      };
      ScriptTarget?: Record<string, unknown>;
    };
  };
  Range: new (
    startLineNumber: number,
    startColumn: number,
    endLineNumber: number,
    endColumn: number
  ) => unknown;
};

@Component({
  selector: 'app-client-script-studio',
  imports: [FormsModule, EditorComponent, IconComponent, VantWrapperComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './client-script-studio.component.html'
})
export class ClientScriptStudioComponent {
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);
  private readonly overlay = inject(OverlayManagerService);
  private readonly destroyRef = inject(DestroyRef);
  private editorInstance: {
    focus: () => void;
    getSelection: () => unknown;
    executeEdits: (source: string, edits: Array<{ range: unknown; text: string; forceMoveMarkers: boolean }>) => void;
  } | null = null;
  private completionProviderDisposable: { dispose: () => void } | null = null;
  private extraLibDisposable: { dispose: () => void } | null = null;

  readonly documents = input<WorkspaceDocumentSummary[]>([]);
  readonly initialDocumentType = input<string | null>(null);
  readonly initialEnabled = input(true);
  readonly initialVersion = input<string | null>(null);
  readonly initialScript = input('');
  readonly metadata = input<Record<string, unknown>>({});
  readonly linkDataSource = input<any>(undefined);
  readonly linkRequestObserver = input<any>(undefined);

  protected readonly selectedDocumentType = signal<string>('');
  protected readonly enabled = signal(true);
  protected readonly version = signal('');
  protected readonly script = signal('');
  protected readonly saving = signal(false);
  protected readonly previewing = signal(false);
  protected readonly monacoOptions = {
    language: 'javascript',
    theme: 'vs',
    minimap: { enabled: false },
    wordWrap: 'on',
    automaticLayout: true,
    fontSize: 13,
    lineNumbersMinChars: 3,
    quickSuggestions: true,
    suggestOnTriggerCharacters: true,
    tabSize: 2
  };
  protected readonly apiSnippets = CLIENT_SCRIPT_API_SNIPPETS;
  protected readonly normalDocuments = computed(() =>
    this.documents().filter(
      document => !document.isChild && document.module !== 'core' && document.doctype !== 'ClientScript'
    )
  );
  private readonly currentScript = toSignal(
    toObservable(this.selectedDocumentType).pipe(
      switchMap(documentType => {
        if (!documentType) {
          return of(null);
        }
        return this.http.getClientScript(documentType, true).pipe(catchError(() => of(null)));
      })
    ),
    { initialValue: null }
  );
  protected readonly previewRuntime = toSignal(
    toObservable(this.selectedDocumentType).pipe(
      switchMap(documentType => {
        if (!documentType) {
          return of(null);
        }
        return this.cache.getFormRuntime(documentType).pipe(catchError(() => of(null)));
      }),
      map(runtime => runtime?.document_type === 'ClientScript' ? null : runtime)
    ),
    { initialValue: null }
  );

  constructor() {
    effect(() => {
      this.selectedDocumentType.set(this.initialDocumentType() ?? '');
      this.enabled.set(this.initialEnabled());
      this.version.set(this.initialVersion() ?? '');
    this.script.set(this.initialScript());
    });

    effect(() => {
      const current = this.currentScript();
      if (!current) {
        return;
      }
      this.enabled.set(current.enabled);
      this.version.set(current.version ?? '');
      this.script.set(current.script);
    });

    this.destroyRef.onDestroy(() => {
      this.completionProviderDisposable?.dispose();
      this.extraLibDisposable?.dispose();
    });
  }

  protected save(): void {
    if (!this.selectedDocumentType()) {
      this.overlay.showError('Document Required', 'Choose the target Document for this client script.');
      return;
    }

    this.saving.set(true);
    this.http.saveClientScript(this.selectedDocumentType(), {
      script: this.script(),
      enabled: this.enabled(),
      version: this.version() || null,
      metadata: { source: 'desk-client-script-studio' }
    }).subscribe({
      next: () => {
        this.saving.set(false);
        this.cache.invalidate(this.selectedDocumentType());
        this.overlay.showSuccess('Client Script Saved', 'The client script was saved for the selected Document.');
      },
      error: () => this.saving.set(false)
    });
  }

  protected insertSnippet(snippet: string): void {
    if (this.editorInstance) {
      this.editorInstance.focus();
      this.editorInstance.executeEdits('baobab-client-script-snippet', [
        {
          range: this.editorInstance.getSelection(),
          text: snippet,
          forceMoveMarkers: true
        }
      ]);
      return;
    }

    this.script.update(current => current ? `${current}\n\n${snippet}` : snippet);
  }

  protected togglePreview(): void {
    this.previewing.update(current => !current);
  }

  protected onEditorInit(editor: unknown): void {
    this.editorInstance = editor as typeof this.editorInstance;
    const apiTyping = `
      declare const frm: {
        on(event: string, handler: (value?: unknown, frm?: typeof frm) => void): void;
        validate(): boolean;
        validate_step(): boolean;
        set_value(fieldname: string, value: unknown): void;
        set_value(values: Record<string, unknown>): void;
        get_value(fieldname: string): unknown;
        has_field(fieldname: string, childFieldName?: string): boolean;
        set_df_property(fieldname: string, property: string, value: unknown): void;
        set_filter(fieldname: string, filter: Record<string, unknown>): void;
        set_section_property(sectionId: string, property: string, value: unknown): void;
        refresh_field(fieldname: string): void;
        refresh_link(fieldname: string): void;
        set_intro(message: string, color?: 'green' | 'blue' | 'orange' | 'red'): void;
        msgprint(message: string, indicator?: 'success' | 'error' | 'info' | 'warning'): void;
        confirm(message: string, onConfirm?: () => void, onCancel?: () => void): void;
        prompt(fields: Array<Record<string, unknown>>, callback?: (values: unknown) => void, title?: string, readOnly?: boolean): Promise<unknown | null>;
        throw(message: string): void;
        set_readonly(readonly: boolean): void;
        add_custom_button(label: string, action: (frm: typeof frm) => boolean | void | Promise<boolean | void>, type?: 'primary' | 'secondary' | 'danger' | 'ghost'): void;
        clear_custom_buttons(): void;
        set_button_label(id: 'save' | 'submit' | 'approve' | 'decline', label: string): void;
        set_button_action(id: string, action: (frm: typeof frm) => boolean | void | Promise<boolean | void>): void;
        set_button_property(id: string | string[], property: string, value: unknown): void;
        call(options: {
          method: string;
          args?: Record<string, unknown>;
          callback?: (response: unknown) => void;
          freeze?: boolean;
          freeze_message?: string;
        }): Promise<unknown>;
        reset(): void;
        add_row(fieldname: string, row?: Record<string, unknown>): void;
        remove_row(fieldname: string, index: number): void;
        next_step(): void;
        prev_step(): void;
        go_to_step(indexOrId: number | string): void;
        set_step_hidden(stepId: string, hidden: boolean): void;
        freeze(message?: string): void;
        unfreeze(): void;
        get_doc(doctype: string, name: string): Promise<unknown>;
        new_doc(doctype: string): Promise<void>;
        metadata?: unknown;
      };
      declare const baobab: {
        get_doc(doctype: string, name: string): Promise<unknown>;
        new_doc(doctype: string): Promise<void>;
        today(): string;
        now(): string;
        msgprint(message: string): void;
      };
    `;
    monaco.languages.typescript?.javascriptDefaults?.setDiagnosticsOptions?.({
      noSemanticValidation: false,
      noSyntaxValidation: false
    });
    monaco.languages.typescript?.javascriptDefaults?.setEagerModelSync?.(true);
    monaco.languages.typescript?.javascriptDefaults?.setCompilerOptions?.({
      target: monaco.languages.typescript?.ScriptTarget?.['ESNext'],
      allowNonTsExtensions: true,
      checkJs: true,
      lib: ['esnext', 'dom']
    });
    this.extraLibDisposable?.dispose();
    this.extraLibDisposable = monaco.languages.typescript?.javascriptDefaults?.addExtraLib(apiTyping, 'baobab-client-script.d.ts') ?? null;
    this.completionProviderDisposable?.dispose();
    this.completionProviderDisposable = monaco.languages.registerCompletionItemProvider('javascript', {
      triggerCharacters: ['.', '(', '\'', '"'],
      provideCompletionItems: (model: { getLineContent: (lineNumber: number) => string; getWordUntilPosition: (position: { lineNumber: number; column: number }) => { startColumn: number; endColumn: number; word: string } }, position: { lineNumber: number; column: number }) => {
        const linePrefix = model.getLineContent(position.lineNumber).slice(0, position.column - 1);
        if (!linePrefix.match(/\b(?:frm|baobab)\.\w*$/)) {
          return { suggestions: [] };
        }
        const word = model.getWordUntilPosition(position);
        const range = new monaco.Range(position.lineNumber, word.startColumn, position.lineNumber, word.endColumn);
        const suggestions = [
          ['frm.on', "frm.on('refresh', (_value, frm) => {\n  \n});", 'Register form or field event.'],
          ['frm.validate', 'frm.validate();', 'Run full-form validation.'],
          ['frm.validate_step', 'frm.validate_step();', 'Run current-step validation.'],
          ['frm.set_value', "frm.set_value('fieldname', value);", 'Set a field value.'],
          ['frm.get_value', "frm.get_value('fieldname');", 'Read a field value.'],
          ['frm.set_df_property', "frm.set_df_property('fieldname', 'reqd', true);", 'Update field property.'],
          ['frm.set_filter', "frm.set_filter('link_field', { status: 'Active' });", 'Filter Link field options.'],
          ['frm.refresh_link', "frm.refresh_link('link_field');", 'Refresh Link field options.'],
          ['frm.set_intro', "frm.set_intro('Ready', 'blue');", 'Show intro banner.'],
          ['frm.msgprint', "frm.msgprint('Message', 'info');", 'Show a desk message.'],
          ['frm.confirm', "frm.confirm('Proceed?', () => {\n  \n});", 'Show confirmation dialog.'],
          ['frm.prompt', "await frm.prompt([\n  { label: 'Reason', fieldname: 'reason', fieldtype: 'Data', mandatory: 1 }\n], undefined, 'Provide Reason');", 'Show prompt dialog.'],
          ['frm.throw', "frm.throw('Validation failed');", 'Throw a blocking error.'],
          ['frm.add_custom_button', "frm.add_custom_button('Run Action', async (frm) => {\n  \n}, 'primary');", 'Add custom button.'],
          ['frm.call', "await frm.call({\n  method: 'my_method',\n  args: { key: 'value' }\n});", 'Call backend method.'],
          ['frm.add_row', "frm.add_row('items', { item_code: 'ITEM-001' });", 'Add child row.'],
          ['frm.freeze', "frm.freeze('Loading...');", 'Show loading overlay.'],
          ['baobab.get_doc', "await baobab.get_doc('Document', 'name');", 'Fetch a document.'],
          ['baobab.new_doc', "await baobab.new_doc('Document');", 'Open a new document.'],
          ['baobab.today', 'baobab.today();', 'Get current date string.'],
          ['baobab.now', 'baobab.now();', 'Get current datetime string.']
        ].map(([label, insertText, documentation]) => ({
          label,
          kind: monaco.languages.CompletionItemKind['Function'],
          insertText,
          insertTextRules: monaco.languages.CompletionItemInsertTextRule?.['InsertAsSnippet'],
          documentation,
          range
        }));
        return { suggestions };
      }
    });
  }
}
