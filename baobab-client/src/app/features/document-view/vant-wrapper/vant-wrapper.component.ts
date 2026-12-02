import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import {
  DocumentDefinition,
  VfLinkDataSource,
  VfLinkRequestObserver,
  VfBuilder,
  VfMediaHandler,
  VfMediaResolver,
  VfRenderer,
  VfRendererButtonEvent,
  VfRendererChangeEvent,
  VfToastOutlet
} from 'vant-flow';

@Component({
  selector: 'app-vant-wrapper',
  imports: [VfBuilder, VfRenderer, VfToastOutlet],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './vant-wrapper.component.html',
  styles: [
    ':host { display: block; min-height: 0; height: 100%; width: 100%; }',
    // The form engine labels every filled-in form with its layout version; only form designers care about it.
    ':host ::ng-deep vf-renderer .vf-form-card h2 ~ span.font-mono { display: none; }'
  ]
})
export class VantWrapperComponent {
  readonly document = input<DocumentDefinition | null>(null);
  readonly mode = input<'builder' | 'render'>('render');
  readonly showScriptEditor = input(false);
  readonly readonly = input(false);
  readonly initialData = input<Record<string, unknown> | null>(null);
  readonly metadata = input<Record<string, unknown>>({});
  readonly detachedClientScript = input<string | null>(null);
  readonly mediaHandler = input<VfMediaHandler | null>(null);
  readonly mediaResolver = input<VfMediaResolver | null>(null);
  readonly linkDataSource = input<VfLinkDataSource | null>(null);
  readonly linkRequestObserver = input<VfLinkRequestObserver | null>(null);

  readonly formAction = output<VfRendererButtonEvent>();
  readonly formChange = output<VfRendererChangeEvent>();
  readonly schemaChange = output<DocumentDefinition>();
  protected readonly effectiveDocument = computed(() => {
    const schema = this.document();
    if (!schema) {
      return null;
    }

    const detachedScript = this.detachedClientScript();
    if (!detachedScript) {
      return schema;
    }

    return {
      ...structuredClone(schema),
      client_script: detachedScript
    } satisfies DocumentDefinition;
  });

  protected emitAction(event: VfRendererButtonEvent): void {
    this.formAction.emit(event);
  }

  protected emitChange(event: VfRendererChangeEvent): void {
    this.formChange.emit(event);
  }

  protected emitSchema(document: DocumentDefinition): void {
    this.schemaChange.emit(document);
  }
}
