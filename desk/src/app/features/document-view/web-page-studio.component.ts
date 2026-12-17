import { Tab, TabList, TabPanel, Tabs } from '@angular/aria/tabs';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { disabled, form, FormField } from '@angular/forms/signals';
import { Router } from '@angular/router';
import type { editor } from 'monaco-editor';
import { EditorComponent } from 'ngx-monaco-editor-v2';

import { isRecordConflict } from '../../core/errors/record-conflict';
import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';

type WebPageSourceTab = 'template' | 'script' | 'styles';

interface WebPageModuleOption {
  id: string;
  title: string;
}

@Component({
  selector: 'app-web-page-studio',
  imports: [Tab, TabList, TabPanel, Tabs, FormField, EditorComponent, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './web-page-studio.component.html',
  styles: [`
    :host {
      display: flex;
      height: 100%;
      min-height: 0;
      flex: 1 1 auto;
      width: 100%;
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
export class WebPageStudioComponent {
  private readonly http = inject(BaobabHttpService);
  private readonly overlay = inject(OverlayManagerService);
  private readonly router = inject(Router);
  private editorInstance: {
    layout: () => void;
    getAction?: (id: string) => { run: () => Promise<void> } | null;
  } | null = null;

  readonly initialRecord = input<BaobabDocument | null>(null);
  readonly documentName = input<string | null>(null);
  readonly readonly = input(false);
  /** The page was changed by someone else while it was edited here. */
  readonly conflict = output<void>();

  private loadedVersion: unknown = null;

  protected readonly title = signal('');
  protected readonly module = signal('');
  protected readonly routePath = signal('');
  protected readonly enabled = signal(true);
  protected readonly isPublic = signal(false);
  protected readonly template = signal('');
  protected readonly script = signal('');
  protected readonly styles = signal('');
  protected readonly activeTab = signal<WebPageSourceTab>('template');
  protected readonly fields = {
    title: form(this.title, path => disabled(path, this.readonly)),
    module: form(this.module, path => disabled(path, this.readonly)),
    routePath: form(this.routePath, path => disabled(path, this.readonly)),
    enabled: form(this.enabled, path => disabled(path, this.readonly)),
    isPublic: form(this.isPublic, path => disabled(path, this.readonly))
  };
  private readonly sources = { template: form(this.template), script: form(this.script), styles: form(this.styles) };
  /** What the editor writes to: the source of the open tab. */
  protected readonly source = computed(() => this.sources[this.activeTab()]);
  protected readonly saving = signal(false);
  protected readonly panelCollapsed = signal(false);
  protected readonly moduleOptions = signal<WebPageModuleOption[]>([]);

  protected readonly hasUnsavedChanges = computed(() => {
    const source = this.initialRecord();
    if (!source) {
      return this.title().trim().length > 0 || this.template().trim().length > 0 || this.script().trim().length > 0 || this.styles().trim().length > 0;
    }
      return (
        this.title() !== String(source['title'] ?? '') ||
        this.module() !== String(source['module'] ?? '') ||
        this.routePath() !== String(source['route_path'] ?? '') ||
        this.enabled() !== (source['enabled'] !== false) ||
        this.isPublic() !== Boolean(source['is_public']) ||
      this.template() !== String(source['template'] ?? '') ||
      this.script() !== String(source['script'] ?? '') ||
      this.styles() !== String(source['styles'] ?? '')
    );
  });

  protected readonly monacoOptions = computed<editor.IStandaloneEditorConstructionOptions>(() => ({
    language: this.activeTab() === 'template' ? 'html' : this.activeTab() === 'styles' ? 'css' : 'javascript',
    theme: 'vs-dark',
    minimap: { enabled: false },
    automaticLayout: true,
    fontSize: 13,
    lineHeight: 22,
    fontFamily: "'JetBrains Mono', 'Fira Code', 'Cascadia Code', monospace",
    wordWrap: 'on',
    formatOnPaste: true,
    formatOnType: true,
    scrollBeyondLastLine: false,
    padding: { top: 16, bottom: 24 },
    readOnly: this.readonly()
  }));

  constructor() {
    effect(() => {
      const source = this.initialRecord();
      this.loadedVersion = source?.['version'];
      this.title.set(String(source?.['title'] ?? ''));
      this.module.set(String(source?.['module'] ?? ''));
      this.routePath.set(String(source?.['route_path'] ?? ''));
      this.enabled.set(source?.['enabled'] !== false);
      this.isPublic.set(Boolean(source?.['is_public']));
      this.template.set(String(source?.['template'] ?? ''));
      this.script.set(String(source?.['script'] ?? ''));
      this.styles.set(String(source?.['styles'] ?? ''));
    });

    this.http.getLookupOptions('/api/core/document/Module/options', '', 100).subscribe({
      next: response => {
        const items = Array.isArray(response.items) ? response.items : [];
        this.moduleOptions.set(
          items
            .map(item => ({
              id: String(item['id'] ?? ''),
              title: String(item['title'] ?? item['id'] ?? '')
            }))
            .filter(item => item.id.length > 0)
        );
      },
      error: () => {
        this.moduleOptions.set([]);
      }
    });
  }

  protected selectTab(tab: WebPageSourceTab): void {
    this.activeTab.set(tab);
    this.queueEditorLayout();
  }

  protected openPage(): void {
    const path = this.routePath().trim();
    if (!path) {
      return;
    }
    void this.router.navigateByUrl(path.startsWith('/') ? path : `/${path}`);
  }

  protected togglePanel(): void {
    this.panelCollapsed.update(current => !current);
    this.queueEditorLayout();
  }

  protected formatCurrentSource(): void {
    void this.editorInstance?.getAction?.('editor.action.formatDocument')?.run();
  }

  protected onEditorInit(editor: { layout: () => void }): void {
    this.editorInstance = editor;
    this.queueEditorLayout();
  }

  protected save(): void {
    if (this.readonly() || this.saving()) {
      return;
    }

    this.saving.set(true);
    this.http.saveDocument('WebPage', this.documentName(), {
      title: this.title().trim(),
      module: this.module().trim(),
      route_path: this.routePath().trim(),
      enabled: this.enabled(),
      is_public: this.isPublic(),
      template: this.template(),
      script: this.script(),
      styles: this.styles(),
      ...(this.documentName() ? { version: this.loadedVersion } : {})
    }).subscribe({
      next: saved => {
        this.saving.set(false);
        this.loadedVersion = saved['version'];
        this.title.set(String(saved['title'] ?? ''));
        this.module.set(String(saved['module'] ?? ''));
        this.routePath.set(String(saved['route_path'] ?? ''));
        this.enabled.set(saved['enabled'] !== false);
        this.isPublic.set(Boolean(saved['is_public']));
        this.template.set(String(saved['template'] ?? ''));
        this.script.set(String(saved['script'] ?? ''));
        this.styles.set(String(saved['styles'] ?? ''));
        this.overlay.showSuccess('Web Page Saved', 'The webpage source was saved.');
        if (!this.documentName() && typeof saved['name'] === 'string') {
          void this.router.navigate(['/', DESK_ROUTE, APP_ROUTE, 'WebPage', saved['name']]);
        }
      },
      error: (error: unknown) => {
        this.saving.set(false);
        if (isRecordConflict(error)) this.conflict.emit();
      }
    });
  }

  private queueEditorLayout(): void {
    requestAnimationFrame(() => {
      this.editorInstance?.layout();
    });
  }
}
