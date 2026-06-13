import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import {
  DocumentDefinition,
  VfLinkDataSource,
  VfLinkRequestObserver,
  VfBuilder,
  VfMediaHandler,
  VfMediaResolver,
  VfRenderer,
  VfRendererButtonEvent
} from 'vant-flow';

@Component({
  selector: 'app-vant-wrapper',
  imports: [VfBuilder, VfRenderer],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './vant-wrapper.component.html',
  styles: [':host { display: block; min-height: 800px; height: 100%; width: 100%; }']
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
  readonly schemaChange = output<DocumentDefinition>();
  readonly clientScriptChange = output<string>();

  protected emitAction(event: VfRendererButtonEvent): void {
    this.formAction.emit(event);
  }

  protected emitSchema(document: DocumentDefinition): void {
    this.schemaChange.emit(document);
  }

  protected emitClientScript(script: string): void {
    this.clientScriptChange.emit(script);
  }
}
