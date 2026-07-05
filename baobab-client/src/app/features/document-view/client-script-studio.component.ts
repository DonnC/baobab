import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { catchError, forkJoin, map, of, switchMap } from 'rxjs';
import { EditorComponent } from 'ngx-monaco-editor-v2';
import type { DocumentDefinition, DocumentField } from 'vant-flow';

import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { SchemaCacheService } from '../../data-access/cache/schema-cache.service';
import { BaobabDocumentRuntimeDescriptor, WorkspaceDocumentSummary } from '../../data-access/models/baobab-api.models';
import { IconComponent } from '../../shared/ui/icon/icon.component';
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

const FRM_METHOD_COMPLETIONS = [
  { label: 'on', insertText: "on('${1:event}', (${2:val}, ${3:frm}) => {\n  $0\n})", documentation: 'Listen to field or form events.' },
  { label: 'validate', insertText: 'validate()', documentation: 'Run full-form validation.' },
  { label: 'validate_step', insertText: 'validate_step()', documentation: 'Run current step validation.' },
  { label: 'set_value', insertText: "set_value('${1:fieldname}', ${2:value})", documentation: 'Set a field value.' },
  { label: 'get_value', insertText: "get_value('${1:fieldname}')", documentation: 'Read a field value.' },
  { label: 'has_field', insertText: "has_field('${1:fieldname}')", documentation: 'Check whether a field exists. Also supports arrays with { mode: "all" | "any" }.' },
  { label: 'set_df_property', insertText: "set_df_property('${1:fieldname}', '${2:read_only}', ${3:true})", documentation: 'Change runtime field properties.' },
  { label: 'set_filter', insertText: "set_filter('${1:fieldname}', { ${2:key}: ${3:value} })", documentation: 'Replace a Link field filter set.' },
  { label: 'refresh_link', insertText: "refresh_link('${1:fieldname}')", documentation: 'Force a Link field to reload.' },
  { label: 'is_new', insertText: 'is_new()', documentation: 'Check whether the form is a brand new unsaved record.' },
  { label: 'set_section_property', insertText: "set_section_property('${1:sectionId}', '${2:hidden}', ${3:true})", documentation: 'Change section runtime properties.' },
  { label: 'set_intro', insertText: "set_intro('${1:message}', '${2:blue}')", documentation: 'Show a top intro banner.' },
  { label: 'msgprint', insertText: "msgprint('${1:message}', '${2:info}')", documentation: 'Show a toast message.' },
  { label: 'confirm', insertText: "confirm('${1:message}', () => {\n  $0\n})", documentation: 'Show a confirm dialog.' },
  { label: 'prompt', insertText: "prompt([\n  { label: '${1:Reason}', fieldname: '${2:reason}', fieldtype: 'Data', mandatory: 1 }\n], undefined, '${3:Provide Reason}')", documentation: 'Show a prompt dialog and resolve entered values.' },
  { label: 'throw', insertText: "throw('${1:message}')", documentation: 'Show an error and stop execution.' },
  { label: 'set_readonly', insertText: 'set_readonly(true)', documentation: 'Toggle whole-form readonly mode.' },
  { label: 'add_custom_button', insertText: "add_custom_button('${1:Label}', async (frm) => {\n  $0\n}, '${2:primary}')", documentation: 'Add a custom action button to the renderer header.' },
  { label: 'clear_custom_buttons', insertText: 'clear_custom_buttons()', documentation: 'Remove all custom buttons.' },
  { label: 'set_button_label', insertText: "set_button_label('${1:submit}', '${2:New Label}')", documentation: 'Change a default button label.' },
  { label: 'set_button_action', insertText: "set_button_action('${1:decline}', async (frm) => {\n  $0\n})", documentation: 'Override a default action button handler.' },
  { label: 'set_button_property', insertText: "set_button_property('${1:submit}', '${2:visible}', ${3:false})", documentation: 'Change default action button properties.' },
  { label: 'call', insertText: "call({\n  method: '${1:my_method}',\n  args: { ${2:key}: ${3:value} }\n})", documentation: 'Call a host/backend method.' },
  { label: 'reset', insertText: 'reset()', documentation: 'Reset the form to defaults.' },
  { label: 'add_row', insertText: "add_row('${1:tableFieldname}', { ${2:key}: ${3:value} })", documentation: 'Add a row to a table field.' },
  { label: 'remove_row', insertText: "remove_row('${1:tableFieldname}', ${2:index})", documentation: 'Remove a table row.' },
  { label: 'next_step', insertText: 'next_step()', documentation: 'Go to the next visible step.' },
  { label: 'prev_step', insertText: 'prev_step()', documentation: 'Go to the previous visible step.' },
  { label: 'go_to_step', insertText: "go_to_step('${1:step_id}')", documentation: 'Jump to a step by id or index.' },
  { label: 'set_step_hidden', insertText: "set_step_hidden('${1:step_id}', true)", documentation: 'Hide or show a step.' },
  { label: 'freeze', insertText: "freeze('${1:Loading...}')", documentation: 'Show a global loading overlay.' },
  { label: 'unfreeze', insertText: 'unfreeze()', documentation: 'Hide the global loading overlay.' }
] as const;

const BAOBAB_METHOD_COMPLETIONS = [
  { label: 'get_doc', insertText: "get_doc('${1:Document}', '${2:name}')", documentation: 'Fetch one Baobab document.' },
  { label: 'new_doc', insertText: "new_doc('${1:Document}')", documentation: 'Open a new Baobab document route.' },
  { label: 'today', insertText: 'today()', documentation: 'Get the current date string.' },
  { label: 'now', insertText: 'now()', documentation: 'Get the current datetime string.' },
  { label: 'msgprint', insertText: "msgprint('${1:message}')", documentation: 'Show a quick desk message.' }
] as const;

@Component({
  selector: 'app-client-script-studio',
  imports: [FormsModule, EditorComponent, IconComponent, VantWrapperComponent],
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
  private readonly overlay = inject(OverlayManagerService);
  private readonly destroyRef = inject(DestroyRef);
  private editorInstance: {
    focus: () => void;
    layout?: () => void;
    updateOptions?: (options: Record<string, unknown>) => void;
    addCommand?: (keybinding: number, handler: () => void, context?: string) => void;
    trigger?: (source: string, handlerId: string, payload: unknown) => void;
    getSelection: () => unknown;
    getValue?: () => string;
    executeEdits: (source: string, edits: Array<{ range: unknown; text: string; forceMoveMarkers: boolean }>) => void;
  } | null = null;
  private monacoInstance: MonacoRuntime | null = null;
  private completionProviderDisposable: { dispose: () => void } | null = null;
  private extraLibDisposable: { dispose: () => void } | null = null;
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
  protected readonly monacoOptions = {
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
        { label: 'baobab.new_doc', code: "await baobab.new_doc('Project');" }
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
  protected readonly childRuntimeMap = toSignal(
    toObservable(this.previewRuntime).pipe(
      switchMap(runtime => {
        if (!runtime) {
          return of(new Map<string, BaobabDocumentRuntimeDescriptor | null>());
        }

        const childTargets = collectChildRuntimeTargets(runtime.vant_schema);
        if (childTargets.length === 0) {
          return of(new Map<string, BaobabDocumentRuntimeDescriptor | null>());
        }

        return forkJoin(
          childTargets.map(doctype =>
            this.cache.getFormRuntime(doctype).pipe(
              map(childRuntime => [doctype, childRuntime] as const),
              catchError(() => of([doctype, null] as const))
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
    return buildFieldExplorer(runtime.vant_schema, this.childRuntimeMap());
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

    const apiTyping = `
      declare interface DocumentField {
        label?: string;
        fieldname: string;
        fieldtype: string;
        options?: string;
        description?: string;
        placeholder?: string;
        default?: any;
        mandatory?: number;
        read_only?: number;
        hidden?: number;
        regex?: string;
        link_config?: {
          data_source: string;
          mapping: { id: string; title: string; description?: string };
          filters?: Record<string, any>;
          method?: 'GET' | 'POST';
          search_param?: string;
          limit_param?: string;
          results_path?: string;
          cache?: boolean;
          min_query_length?: number;
          page_size?: number;
        };
      }

      declare interface VfFieldQuery {
        field: string;
        child?: string;
      }

      declare interface VfButtonActionContext {
        action: string;
        label: string;
        source: 'default' | 'custom';
      }

      declare const frm: {
        on(event: string, handler: (value?: unknown, frm?: typeof frm) => void): void;
        validate(): boolean;
        validate_step(): boolean;
        set_value(fieldname: string, value: unknown): void;
        set_value(values: Record<string, unknown>): void;
        get_value(fieldname: string): unknown;
        is_new(): boolean;
        has_field(fieldname: string, childFieldName?: string): boolean;
        has_field(fields: Array<string | VfFieldQuery>, options?: { mode?: 'all' | 'any' }): boolean;
        set_df_property(fieldname: string, property: string, value: unknown): void;
        set_filter(fieldname: string, filter: Record<string, unknown>): void;
        refresh_link(fieldname: string): void;
        set_section_property(sectionId: string, property: string, value: unknown): void;
        refresh_field(fieldname: string): void;
        set_intro(message: string, color?: 'green' | 'blue' | 'orange' | 'red'): void;
        msgprint(message: string, indicator?: 'success' | 'error' | 'info' | 'warning'): void;
        confirm(message: string, onConfirm?: () => void, onCancel?: () => void): void;
        prompt(fields: DocumentField[], callback?: (values: unknown) => void, title?: string, readOnly?: boolean): Promise<unknown | null>;
        throw(message: string): void;
        set_readonly(readonly: boolean): void;
        add_custom_button(label: string, action: (frm: typeof frm, context?: VfButtonActionContext) => boolean | void | Promise<boolean | void>, type?: 'primary' | 'secondary' | 'danger' | 'ghost', disable_on_readonly?: boolean): void;
        clear_custom_buttons(): void;
        set_button_label(id: 'save' | 'submit' | 'approve' | 'decline', label: string): void;
        set_button_action(id: string, action: (frm: typeof frm, context?: VfButtonActionContext) => boolean | void | Promise<boolean | void>): void;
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

    this.monacoInstance.languages.typescript?.javascriptDefaults?.setDiagnosticsOptions?.({
      noSemanticValidation: false,
      noSyntaxValidation: false
    });
    this.monacoInstance.languages.typescript?.javascriptDefaults?.setEagerModelSync?.(true);
    this.monacoInstance.languages.typescript?.javascriptDefaults?.setCompilerOptions?.({
      target: this.monacoInstance.languages.typescript?.ScriptTarget?.['ESNext'],
      allowNonTsExtensions: true,
      checkJs: true,
      lib: ['esnext', 'dom']
    });

    this.extraLibDisposable?.dispose();
    this.extraLibDisposable =
      this.monacoInstance.languages.typescript?.javascriptDefaults?.addExtraLib(apiTyping, 'baobab-client-script.d.ts') ?? null;

    this.completionProviderDisposable?.dispose();
    this.completionProviderDisposable = this.monacoInstance.languages.registerCompletionItemProvider('javascript', {
      triggerCharacters: ['.', '(', '\'', '"'],
      provideCompletionItems: (model: { getLineContent: (lineNumber: number) => string; getWordUntilPosition: (position: { lineNumber: number; column: number }) => { startColumn: number; endColumn: number; word: string } }, position: { lineNumber: number; column: number }) => {
        const linePrefix = model.getLineContent(position.lineNumber).slice(0, position.column - 1);
        const frmMatch = linePrefix.match(/\bfrm\.\w*$/);
        const baobabMatch = linePrefix.match(/\bbaobab\.\w*$/);
        if (!frmMatch && !baobabMatch) {
          return { suggestions: [] };
        }

        const word = model.getWordUntilPosition(position);
        const range = new this.monacoInstance!.Range(position.lineNumber, word.startColumn, position.lineNumber, word.endColumn);
        const suggestionsSource = frmMatch
          ? FRM_METHOD_COMPLETIONS.map(item => ({
              label: `frm.${item.label}`,
              insertText: item.insertText,
              documentation: item.documentation
            }))
          : BAOBAB_METHOD_COMPLETIONS.map(item => ({
              label: `baobab.${item.label}`,
              insertText: item.insertText,
              documentation: item.documentation
            }));

        return {
          suggestions: suggestionsSource.map(({ label, insertText, documentation }) => ({
            label,
            kind: this.monacoInstance?.languages.CompletionItemKind['Function'],
            insertText,
            insertTextRules: this.monacoInstance?.languages.CompletionItemInsertTextRule?.['InsertAsSnippet'],
            documentation,
            sortText: '0000',
            range
          }))
        };
      }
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
    const frmMatch = linePrefix.match(/\bfrm\.(\w*)$/);
    const baobabMatch = linePrefix.match(/\bbaobab\.(\w*)$/);
    if (!frmMatch && !baobabMatch) {
      return false;
    }

    const typedPrefix = frmMatch?.[1] ?? baobabMatch?.[1] ?? '';
    const completions = frmMatch ? FRM_METHOD_COMPLETIONS : BAOBAB_METHOD_COMPLETIONS;
    const matchedCompletion =
      completions.find(item => item.label.startsWith(typedPrefix)) ??
      completions[0];

    if (!matchedCompletion) {
      return false;
    }

    editor.trigger?.('keyboard', 'editor.action.insertSnippet', {
      snippet: matchedCompletion.insertText,
      overwriteBefore: typedPrefix.length,
      overwriteAfter: 0,
      undoStopBefore: true,
      undoStopAfter: true
    });
    this.script.set(editor.getValue?.() ?? this.script());
    return true;
  }
}
