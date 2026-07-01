import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal } from '@angular/core';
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
    lineNumbersMinChars: 3
  };
  protected readonly apiSnippets = CLIENT_SCRIPT_API_SNIPPETS;
  protected readonly normalDocuments = computed(() => this.documents().filter(document => !document.isChild));
  private readonly currentScript = toSignal(
    toObservable(this.selectedDocumentType).pipe(
      switchMap(documentType => {
        if (!documentType) {
          return of(null);
        }
        return this.http.getClientScript(documentType).pipe(catchError(() => of(null)));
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
    this.script.update(current => current ? `${current}\n\n${snippet}` : snippet);
  }

  protected togglePreview(): void {
    this.previewing.update(current => !current);
  }
}
