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
  styles: [':host { display: block; min-height: 0; height: 100%; width: 100%; }']
})
export class VantWrapperComponent {
  readonly document = input<DocumentDefinition | null>(null);
  readonly mode = input<'builder' | 'render'>('render');
  /** What a filled-in form is headed with: the document's label rather than its type name. */
  readonly displayTitle = input<string | null>(null);
  /** The app's label under the heading, rather than the raw module id. */
  readonly displayModule = input<string | null>(null);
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
    const loneGeneratedSection = this.mode() !== 'builder' && schema.sections?.length === 1
      && !schema.is_stepper && /^main$/i.test(schema.sections[0].label ?? '');
    const rendering = this.mode() !== 'builder';
    const serverReadOnly = rendering && Boolean(this.metadata()['read_only']);
    const title = rendering ? this.displayTitle() : null;
    const module = rendering ? this.displayModule() : null;
    if (!detachedScript && !loneGeneratedSection && !title && !module && !serverReadOnly) {
      return schema;
    }

    const effective: DocumentDefinition = structuredClone(schema);
    if (serverReadOnly) effective.actions = {...effective.actions, submit: {label: 'Save', ...effective.actions?.submit, visible: false}};
    if (title) {
      effective.name = title;
    }
    if (module) {
      effective.module = module;
    }
    if (detachedScript) {
      effective.client_script = detachedScript;
    }
    if (loneGeneratedSection) {
      // A single "Main" section is a placeholder from generated layouts; a filled-in form doesn't need the heading.
      effective.sections[0] = { ...effective.sections[0], label: '', description: '' };
    }
    return effective;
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
