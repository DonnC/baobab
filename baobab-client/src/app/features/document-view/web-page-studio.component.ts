import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { EditorComponent } from 'ngx-monaco-editor-v2';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';

type WebPageSourceTab = 'template' | 'script' | 'styles';

@Component({
  selector: 'app-web-page-studio',
  imports: [FormsModule, EditorComponent, IconComponent],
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
  } | null = null;

  readonly initialRecord = input<BaobabDocument | null>(null);
  readonly documentName = input<string | null>(null);
  readonly readonly = input(false);

  protected readonly title = signal('');
  protected readonly module = signal('');
  protected readonly routePath = signal('');
  protected readonly pageType = signal('Angular');
  protected readonly enabled = signal(true);
  protected readonly isPublic = signal(false);
  protected readonly icon = signal('');
  protected readonly componentName = signal('');
  protected readonly template = signal('');
  protected readonly script = signal('');
  protected readonly styles = signal('');
  protected readonly activeTab = signal<WebPageSourceTab>('template');
  protected readonly saving = signal(false);
  protected readonly panelCollapsed = signal(false);

  protected readonly hasUnsavedChanges = computed(() => {
    const source = this.initialRecord();
    if (!source) {
      return this.title().trim().length > 0 || this.template().trim().length > 0 || this.script().trim().length > 0 || this.styles().trim().length > 0;
    }
    return (
      this.title() !== String(source['title'] ?? '') ||
      this.module() !== String(source['module'] ?? '') ||
      this.routePath() !== String(source['route_path'] ?? '') ||
      this.pageType() !== String(source['page_type'] ?? 'Angular') ||
      this.enabled() !== (source['enabled'] !== false) ||
      this.isPublic() !== Boolean(source['is_public']) ||
      this.icon() !== String(source['icon'] ?? '') ||
      this.componentName() !== String(source['component_name'] ?? '') ||
      this.template() !== String(source['template'] ?? '') ||
      this.script() !== String(source['script'] ?? '') ||
      this.styles() !== String(source['styles'] ?? '')
    );
  });

  protected readonly monacoOptions = computed(() => ({
    language: this.activeTab() === 'template' ? 'html' : this.activeTab() === 'styles' ? 'css' : 'javascript',
    theme: 'vs-dark',
    minimap: { enabled: false },
    automaticLayout: true,
    fontSize: 13,
    lineHeight: 22,
    fontFamily: "'JetBrains Mono', 'Fira Code', 'Cascadia Code', monospace",
    wordWrap: 'on',
    scrollBeyondLastLine: false,
    padding: { top: 16, bottom: 24 },
    readOnly: this.readonly()
  }));

  constructor() {
    effect(() => {
      const source = this.initialRecord();
      this.title.set(String(source?.['title'] ?? ''));
      this.module.set(String(source?.['module'] ?? ''));
      this.routePath.set(String(source?.['route_path'] ?? ''));
      this.pageType.set(String(source?.['page_type'] ?? 'Angular'));
      this.enabled.set(source?.['enabled'] !== false);
      this.isPublic.set(Boolean(source?.['is_public']));
      this.icon.set(String(source?.['icon'] ?? ''));
      this.componentName.set(String(source?.['component_name'] ?? ''));
      this.template.set(String(source?.['template'] ?? ''));
      this.script.set(String(source?.['script'] ?? ''));
      this.styles.set(String(source?.['styles'] ?? ''));
    });
  }

  protected selectTab(tab: WebPageSourceTab): void {
    this.activeTab.set(tab);
    this.queueEditorLayout();
  }

  protected currentSource(): string {
    return this.activeTab() === 'template'
      ? this.template()
      : this.activeTab() === 'script'
        ? this.script()
        : this.styles();
  }

  protected updateCurrentSource(value: string): void {
    if (this.activeTab() === 'template') {
      this.template.set(value);
      return;
    }
    if (this.activeTab() === 'script') {
      this.script.set(value);
      return;
    }
    this.styles.set(value);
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

  protected onEditorInit(editor: { layout: () => void }): void {
    this.editorInstance = editor;
    this.queueEditorLayout();
  }

  protected save(): void {
    if (this.readonly()) {
      return;
    }

    this.saving.set(true);
    this.http.saveDocument('WebPage', this.documentName(), {
      title: this.title().trim(),
      module: this.module().trim(),
      route_path: this.routePath().trim(),
      page_type: this.pageType(),
      enabled: this.enabled(),
      is_public: this.isPublic(),
      icon: this.icon().trim(),
      component_name: this.componentName().trim(),
      template: this.template(),
      script: this.script(),
      styles: this.styles()
    }).subscribe({
      next: saved => {
        this.saving.set(false);
        this.title.set(String(saved['title'] ?? ''));
        this.module.set(String(saved['module'] ?? ''));
        this.routePath.set(String(saved['route_path'] ?? ''));
        this.pageType.set(String(saved['page_type'] ?? 'Angular'));
        this.enabled.set(saved['enabled'] !== false);
        this.isPublic.set(Boolean(saved['is_public']));
        this.icon.set(String(saved['icon'] ?? ''));
        this.componentName.set(String(saved['component_name'] ?? ''));
        this.template.set(String(saved['template'] ?? ''));
        this.script.set(String(saved['script'] ?? ''));
        this.styles.set(String(saved['styles'] ?? ''));
        this.overlay.showSuccess('Web Page Saved', 'The webpage source was saved.');
        if (!this.documentName() && typeof saved['name'] === 'string') {
          void this.router.navigate(['/', DESK_ROUTE, APP_ROUTE, 'WebPage', saved['name']]);
        }
      },
      error: () => {
        this.saving.set(false);
      }
    });
  }

  private queueEditorLayout(): void {
    requestAnimationFrame(() => {
      this.editorInstance?.layout();
    });
  }
}
