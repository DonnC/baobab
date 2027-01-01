import { readonlyDatetimeLocal } from '../../../utils/helpers/datetime-display.helper';
import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import {
  DocumentDefinition,
  VfLinkDataSource,
  VfLinkRequestObserver,
  VfBuilder,
  VfMediaHandler,
  VfMediaResolver, VfSecretHandler,
  VfRenderer,
  VfRendererButtonEvent,
  VfFormContext,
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
  readonly secretHandler = input<VfSecretHandler | null>(null);
  readonly linkDataSource = input<VfLinkDataSource | null>(null);
  readonly linkRequestObserver = input<VfLinkRequestObserver | null>(null);

  protected readonly rendererData = computed(() => {
    const data = this.initialData() ?? {};
    if (!this.readonly() && !this.metadata()['read_only']) return data;
    const display = {...data};
    const form = this.effectiveDocument();
    for (const section of [...(form?.sections ?? []), ...(form?.steps ?? []).flatMap(step => step.sections ?? [])]) {
      for (const column of section.columns ?? []) {
        for (const field of column.fields ?? []) {
          if (field.fieldtype === 'Datetime') display[field.fieldname] = readonlyDatetimeLocal(data[field.fieldname]);
        }
      }
    }
    return display;
  });

  readonly formAction = output<VfRendererButtonEvent>();
  readonly formReady = output<VfFormContext>();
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
    // A form whose designer named no button saves with "Save", not the form builder's generic "Submit".
    const unnamedSubmit = rendering && !schema.actions?.submit?.label;
    if (!detachedScript && !loneGeneratedSection && !title && !module && !serverReadOnly && !unnamedSubmit) {
      return schema;
    }

    const effective: DocumentDefinition = structuredClone(schema);
    if (unnamedSubmit) effective.actions = {...effective.actions, submit: {visible: true, ...effective.actions?.submit, label: 'Save'}};
    if (serverReadOnly) {
      effective.actions = {...effective.actions, submit: {label: 'Save', ...effective.actions?.submit, visible: false}};
      // Vant1.2's per-field overlay masks Link navigation. Document-level readonly still locks every input.
      for (const section of [...effective.sections, ...(effective.steps ?? []).flatMap(step => step.sections)]) {
        for (const column of section.columns) for (const field of column.fields) {
          if (field.fieldtype === 'Link') delete field.read_only;
        }
      }
    }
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
