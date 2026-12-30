import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal } from '@angular/core';
import { form, FormField } from '@angular/forms/signals';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { catchError, forkJoin, map, of, switchMap } from 'rxjs';
import type { editor } from 'monaco-editor';
import { EditorComponent } from 'ngx-monaco-editor-v2';
import {
  matchVfScriptEditorCompletion,
  registerVfScriptEditorSupport,
  type DocumentDefinition,
  type DocumentField
} from 'vant-flow';
import { composeForm } from 'vant-flow';
import { VF_BAOBAB_SCRIPT_NAMESPACE } from 'vant-flow/baobab';
import { BbIcon, BbOverlay } from '@baobab/ui-angular';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabDocumentRuntimeDescriptor, WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';
import { VantWrapperComponent } from './vant-wrapper/vant-wrapper.component';

interface ClientScriptSnippetGroup {
  name: string;
  items: Array<{
    label: string;
    code: string;
  }>;
}

interface ScriptFieldExplorerItem {
  fieldname: string;
  label: string;
  fieldtype: string;
  options?: string | null;
  children?: ScriptFieldExplorerItem[];
}

type MonacoRuntime = {
  KeyCode?: Record<string, number>;
  Range: new (startLineNumber: number, startColumn: number, endLineNumber: number, endColumn: number) => unknown;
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
};

const TABLE_FIELD_TYPES = new Set(['Table', 'JSONTable', 'ChildTable']);

const collectDocumentFields = (document: DocumentDefinition): DocumentField[] => {
  const sectionFields = (document.sections ?? []).flatMap(section =>
    (section.columns ?? []).flatMap(column => column.fields ?? [])
  );
  const stepFields = (document.steps ?? []).flatMap(step =>
    (step.sections ?? []).flatMap(section =>
      (section.columns ?? []).flatMap(column => column.fields ?? [])
    )
  );
  return [...sectionFields, ...stepFields];
};

const collectChildRuntimeTargets = (document: DocumentDefinition): string[] =>
  Array.from(
    new Set(
      collectDocumentFields(document)
        .filter(field => String(field.fieldtype) === 'ChildTable' && typeof field.options === 'string' && field.options.trim().length > 0)
        .map(field => field.options!.trim())
    )
  );

const toFieldExplorerItem = (
  field: Partial<DocumentField>,
  childRuntimeMap: ReadonlyMap<string, BaobabDocumentRuntimeDescriptor | null>
): ScriptFieldExplorerItem => {
  const fieldtype = typeof field.fieldtype === 'string' ? field.fieldtype : 'Data';
  const options = typeof field.options === 'string' ? field.options : null;
  const nestedFields = field.table_fields?.length
    ? field.table_fields.map(column =>
        toFieldExplorerItem(
          {
            fieldname: column.fieldname,
            label: column.label,
            fieldtype: column.fieldtype,
            options: column.options
          },
          childRuntimeMap
        )
      )
    : String(fieldtype) === 'ChildTable' && options
      ? (childRuntimeMap.get(options)?.document_schema.fields ?? []).map(childField => ({
          fieldname: childField.fieldname,
          label: childField.label,
          fieldtype: childField.fieldtype,
          options: childField.options ?? null
        }))
      : [];

  return {
    fieldname: typeof field.fieldname === 'string' ? field.fieldname : '',
    label: typeof field.label === 'string' && field.label.trim() ? field.label : String(field.fieldname ?? ''),
    fieldtype,
    options,
    children: nestedFields.length > 0 ? nestedFields : undefined
  };
};

const buildFieldExplorer = (
  document: DocumentDefinition,
  childRuntimeMap: ReadonlyMap<string, BaobabDocumentRuntimeDescriptor | null>
): ScriptFieldExplorerItem[] =>
  collectDocumentFields(document)
    .filter(field => typeof field.fieldname === 'string' && field.fieldname.trim().length > 0)
    .map(field => toFieldExplorerItem(field, childRuntimeMap));

@Component({
  selector: 'app-client-script-studio',
  imports: [FormField, EditorComponent, BbIcon, VantWrapperComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './client-script-studio.component.html',
  styles: [`
    :host {
      display: flex;
      height: 100%;
      min-height: 0;
      flex: 1 1 auto;
    }

    :host ::ng-deep ngx-monaco-editor,
    :host ::ng-deep .monaco-editor,
    :host ::ng-deep .monaco-editor .overflow-guard,
    :host ::ng-deep .monaco-editor .monaco-scrollable-element,
    :host ::ng-deep ngx-monaco-editor .editor-container {
      display: block;
      height: 100%;
      width: 100%;
    }
  `]
})
export class ClientScriptStudioComponent {
  private readonly http = inject(BaobabHttpService);
  private readonly cache = inject(SchemaCacheService);
  private readonly overlay = inject(BbOverlay);
  private readonly destroyRef = inject(DestroyRef);
  private editorInstance: {
    focus: () => void;
    layout?: () => void;
    updateOptions?: (options: editor.IEditorOptions) => void;
    addCommand?: (keybinding: number, handler: () => void, context?: string) => void;
    trigger?: (source: string, handlerId: string, payload: unknown) => void;
    getSelection: () => unknown;
    getValue?: () => string;
    executeEdits: (source: string, edits: Array<{ range: unknown; text: string; forceMoveMarkers: boolean }>) => void;
  } | null = null;
  private monacoInstance: MonacoRuntime | null = null;
  private scriptSupportRegistration: { dispose: () => void } | null = null;
  private readonly savedDocumentType = signal('');
  private readonly savedEnabled = signal(true);
  private readonly savedVersion = signal('');
  private readonly savedScript = signal('');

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
  protected readonly fields = {
    selectedDocumentType: form(this.selectedDocumentType), version: form(this.version), enabled: form(this.enabled), script: form(this.script)
  };
  protected readonly saving = signal(false);
  protected readonly previewing = signal(false);
  protected readonly fieldExplorerCollapsed = signal(false);
  protected readonly targetPanelCollapsed = signal(false);
  protected readonly hasUnsavedChanges = computed(
    () =>
      this.selectedDocumentType() !== this.savedDocumentType() ||
      this.enabled() !== this.savedEnabled() ||
      this.version() !== this.savedVersion() ||
      this.script() !== this.savedScript()
  );
  protected readonly monacoOptions: editor.IStandaloneEditorConstructionOptions = {
    language: 'javascript',
    theme: 'vs-dark',
    minimap: { enabled: false },
    automaticLayout: true,
    fontSize: 13,
    lineHeight: 22,
    fontFamily: "'JetBrains Mono', 'Fira Code', 'Cascadia Code', monospace",
    lineNumbersMinChars: 3,
    quickSuggestions: {
      other: true,
      comments: false,
      strings: true
    },
    suggestOnTriggerCharacters: true,
    tabSize: 2,
    insertSpaces: true,
    wordWrap: 'on',
    scrollBeyondLastLine: true,
    padding: { top: 16, bottom: 28 },
    renderLineHighlight: 'all',
    bracketPairColorization: { enabled: true },
    formatOnPaste: true,
    formatOnType: true,
    acceptSuggestionOnEnter: 'on',
    tabCompletion: 'on',
    snippetSuggestions: 'top',
    wordBasedSuggestions: 'off',
    suggest: {
      selectionMode: 'always',
      snippetsPreventQuickSuggestions: false
    },
    readOnly: false
  };
  protected readonly snippetGroups: ClientScriptSnippetGroup[] = [
    {
      name: 'Events & Hooks',
      items: [
        { label: 'frm.on(refresh)', code: "frm.on('refresh', (_value, frm) => {\n  \n});" },
        { label: 'frm.on(validate)', code: "frm.on('validate', (_value, frm) => {\n  if (!frm.get_value('email')) {\n    frm.throw('Email is mandatory');\n    return false;\n  }\n});" },
        { label: 'frm.on(field change)', code: "frm.on('fieldname', (val, frm) => {\n  frm.msgprint('Value changed to ' + val);\n});" },
        { label: 'frm.validate', code: "if (!frm.validate()) {\n  return false;\n}" },
        { label: 'frm.validate_step', code: "if (!frm.validate_step()) {\n  return false;\n}" }
      ]
    },
    {
      name: 'UI & Interactions',
      items: [
        { label: 'frm.msgprint', code: "frm.msgprint('Success!', 'success');" },
        { label: 'frm.throw', code: "frm.throw('Error message');" },
        { label: 'frm.confirm', code: "frm.confirm('Proceed?', () => {\n  frm.msgprint('Confirmed');\n});" },
        { label: 'frm.prompt', code: "const vals = await frm.prompt([\n  { label: 'Reason', fieldname: 'reason', fieldtype: 'Data', mandatory: 1 }\n], undefined, 'Provide Reason');\nif (vals?.reason) {\n  console.log(vals.reason);\n}" },
        { label: 'frm.set_intro', code: "frm.set_intro('Welcome to Baobab', 'blue');" }
      ]
    },
    {
      name: 'Form State',
      items: [
        { label: 'frm.set_value', code: "frm.set_value('fieldname', 'value');" },
        { label: 'frm.get_value', code: "const val = frm.get_value('fieldname');" },
        { label: 'frm.is_new', code: "if (frm.is_new()) {\n  frm.set_intro('Creating a new record', 'blue');\n}" },
        { label: 'frm.metadata permissions', code: "const canWrite = frm.metadata?.permissions?.documents?.Project?.write ?? false;\nif (!canWrite) {\n  frm.set_readonly(true);\n}" },
        { label: 'frm.metadata roles', code: "const roles = frm.metadata?.currentUser?.roles ?? [];\nif (!roles.includes('Developer')) {\n  frm.set_df_property('sign_off', 'hidden', true);\n}" },
        { label: 'frm.has_field', code: "if (frm.has_field('comment')) {\n  frm.set_df_property('comment', 'reqd', 1);\n}" },
        { label: 'frm.set_readonly', code: 'frm.set_readonly(true);' },
        { label: 'frm.set_df_property', code: "frm.set_df_property('fieldname', 'read_only', 1);" },
        { label: 'frm.set_filter (Link)', code: "frm.set_filter('item', { category: 'Voucher', brand: frm.get_value('brand') });" },
        { label: 'frm.refresh_link', code: "frm.refresh_link('item');" }
      ]
    },
    {
      name: 'Actions & API',
      items: [
        { label: 'frm.call', code: "await frm.call({\n  method: 'my_method',\n  args: {},\n  freeze: true,\n  callback: (r) => {\n    console.log(r);\n  }\n});" },
        { label: 'frm.add_custom_button', code: "frm.add_custom_button('Custom Button', async (frm) => {\n  const vals = await frm.prompt([\n    { label: 'Reason', fieldname: 'reason', fieldtype: 'Data', mandatory: 1 }\n  ], undefined, 'Provide Reason');\n  if (!vals?.reason) return false;\n  frm.msgprint('Captured: ' + vals.reason);\n}, 'primary');" },
        { label: 'frm.set_button_label', code: "frm.set_button_label('submit', 'Send Now');" },
        { label: 'frm.set_button_action', code: "frm.set_button_action('decline', async (frm) => {\n  if (frm.get_value('comment')) return true;\n  const vals = await frm.prompt([\n    { label: 'Reason', fieldname: 'comment', fieldtype: 'Text', mandatory: 1 }\n  ], undefined, 'Decline Reason');\n  if (!vals?.comment) return false;\n  frm.set_value('comment', vals.comment);\n  return true;\n});" },
        { label: 'baobab.get_doc', code: "const doc = await baobab.get_doc('Project', 'PROJECT-0001');\nconsole.log(doc);" },
        { label: 'baobab.new_doc', code: "await baobab.new_doc('Project');" },
        { label: 'baobab.go_to', code: "await baobab.go_to('/desk/workflows');" },
        { label: 'baobab.reload', code: 'baobab.reload();' }
      ]
    },
    {
      name: 'Form Stepper',
      items: [
        { label: 'frm.next_step', code: 'frm.next_step();' },
        { label: 'frm.prev_step', code: 'frm.prev_step();' },
        { label: 'frm.go_to_step', code: "frm.go_to_step('step_id');" },
        { label: 'frm.set_step_hidden', code: "frm.set_step_hidden('step_id', true);" }
      ]
    }
  ];
  /** A child table never opens as its own form, so a script aimed at one would never run. */
  protected readonly childTarget = computed(() =>
    this.documents().find(document => document.isChild && document.documentType === this.selectedDocumentType()) ?? null
  );
  // Core document types are not offered for new scripts, but a core script already open (such as System Settings')
  // still shows its own target.
  protected readonly normalDocuments = computed(() => {
    const selected = this.selectedDocumentType();
    return this.documents().filter(
      document => document.documentType === selected
        || (!document.isChild && document.module !== 'core' && document.documentType !== 'ClientScript')
    );
  });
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
  protected readonly childRuntimeMap = toSignal(
    toObservable(this.previewRuntime).pipe(
      switchMap(runtime => {
        if (!runtime) {
          return of(new Map<string, BaobabDocumentRuntimeDescriptor | null>());
        }

        const childTargets = collectChildRuntimeTargets(composedSchema(runtime));
        if (childTargets.length === 0) {
          return of(new Map<string, BaobabDocumentRuntimeDescriptor | null>());
        }

        return forkJoin(
          childTargets.map(documentType =>
            this.cache.getFormRuntime(documentType).pipe(
              map(childRuntime => [documentType, childRuntime] as const),
              catchError(() => of([documentType, null] as const))
            )
          )
        ).pipe(map(entries => new Map(entries)));
      })
    ),
    { initialValue: new Map<string, BaobabDocumentRuntimeDescriptor | null>() }
  );
  protected readonly fieldExplorer = computed(() => {
    const runtime = this.previewRuntime();
    if (!runtime) {
      return [];
    }
    return buildFieldExplorer(composedSchema(runtime), this.childRuntimeMap());
  });

  constructor() {
    effect(() => {
      const documentType = this.initialDocumentType() ?? '';
      const enabled = this.initialEnabled();
      const version = this.initialVersion() ?? '';
      const script = this.initialScript();

      this.selectedDocumentType.set(documentType);
      this.enabled.set(enabled);
      this.version.set(version);
      this.script.set(script);

      this.savedDocumentType.set(documentType);
      this.savedEnabled.set(enabled);
      this.savedVersion.set(version);
      this.savedScript.set(script);
    });

    effect(() => {
      const current = this.currentScript();
      if (!current) {
        return;
      }
      const documentType = this.selectedDocumentType();
      const enabled = current.enabled;
      const version = current.version ?? '';
      const script = current.script;

      this.enabled.set(enabled);
      this.version.set(version);
      this.script.set(script);
      this.savedDocumentType.set(documentType);
      this.savedEnabled.set(enabled);
      this.savedVersion.set(version);
      this.savedScript.set(script);
    });

    effect(() => {
      this.previewing();
      this.fieldExplorerCollapsed();
      queueMicrotask(() => this.editorInstance?.layout?.());
    });

    this.destroyRef.onDestroy(() => {
      this.scriptSupportRegistration?.dispose();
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
        this.savedDocumentType.set(this.selectedDocumentType());
        this.savedEnabled.set(this.enabled());
        this.savedVersion.set(this.version());
        this.savedScript.set(this.script());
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
      this.script.set(this.editorInstance.getValue?.() ?? this.script());
      return;
    }

    this.script.update(current => current ? `${current}\n\n${snippet}` : snippet);
  }

  protected insertGroupedSnippet(snippet: string): void {
    if (!snippet) {
      return;
    }
    this.insertSnippet(snippet);
  }

  protected insertOnRefresh(): void {
    this.insertSnippet("frm.on('refresh', (_value, frm) => {\n  \n});");
  }

  protected insertMsgprint(): void {
    this.insertSnippet("frm.msgprint('Hello World', 'info');");
  }

  protected togglePreview(): void {
    this.previewing.update(current => !current);
  }

  protected toggleFieldExplorer(): void {
    this.fieldExplorerCollapsed.update(current => !current);
  }

  protected toggleTargetPanel(): void {
    this.targetPanelCollapsed.update(current => !current);
  }

  protected fieldTypeTone(fieldtype: string): string {
    if (fieldtype === 'Link' || fieldtype === 'Url') {
      return 'text-sky-300';
    }
    if (TABLE_FIELD_TYPES.has(fieldtype)) {
      return 'text-violet-300';
    }
    if (fieldtype === 'Check') {
      return 'text-emerald-300';
    }
    if (fieldtype === 'Date' || fieldtype === 'Datetime' || fieldtype === 'Time') {
      return 'text-amber-300';
    }
    return 'text-zinc-400';
  }

  protected onEditorInit(editor: unknown): void {
    this.editorInstance = editor as typeof this.editorInstance;
    this.editorInstance?.focus?.();
    this.editorInstance?.updateOptions?.(this.monacoOptions);
    queueMicrotask(() => this.editorInstance?.layout?.());

    this.monacoInstance = (window as unknown as { monaco?: MonacoRuntime }).monaco ?? null;
    if (!this.monacoInstance) {
      return;
    }

    if (this.monacoInstance.KeyCode?.['Tab'] && this.editorInstance?.addCommand && this.editorInstance?.trigger) {
      this.editorInstance.addCommand(
        this.monacoInstance.KeyCode['Tab'],
        () => this.editorInstance?.trigger?.('keyboard', 'acceptSelectedSuggestion', {}),
        'suggestWidgetVisible'
      );
      this.editorInstance.addCommand(
        this.monacoInstance.KeyCode['Tab'],
        () => {
          if (this.applyTabCompletion()) {
            return;
          }
          this.editorInstance?.trigger?.('keyboard', 'type', { text: '  ' });
        }
      );
    }

    this.scriptSupportRegistration?.dispose();
    this.scriptSupportRegistration = registerVfScriptEditorSupport(this.monacoInstance, {
      language: 'javascript',
      namespaces: [VF_BAOBAB_SCRIPT_NAMESPACE]
    });
  }

  private applyTabCompletion(): boolean {
    const editor = this.editorInstance as {
      getModel?: () => { getLineContent: (lineNumber: number) => string };
      getPosition?: () => { lineNumber: number; column: number } | null;
      trigger?: (source: string, handlerId: string, payload: unknown) => void;
      getValue?: () => string;
    } | null;

    if (!editor || !this.monacoInstance?.Range) {
      return false;
    }

    const position = editor.getPosition?.();
    const model = editor.getModel?.();
    if (!position || !model) {
      return false;
    }

    const linePrefix = model.getLineContent(position.lineNumber).slice(0, position.column - 1);
    const match = matchVfScriptEditorCompletion(linePrefix, [VF_BAOBAB_SCRIPT_NAMESPACE]);
    if (!match) {
      return false;
    }

    editor.trigger?.('keyboard', 'editor.action.insertSnippet', {
      snippet: match.completion.insertText,
      overwriteBefore: match.typedPrefix.length,
      overwriteAfter: 0,
      undoStopBefore: true,
      undoStopAfter: true
    });
    this.script.set(editor.getValue?.() ?? this.script());
    return true;
  }
}

/** The form scripts see: the original with other apps' custom fields composed on top. */
function composedSchema(runtime: BaobabDocumentRuntimeDescriptor) {
  return composeForm(runtime.vant_schema, runtime.customizations ?? []).document;
}
