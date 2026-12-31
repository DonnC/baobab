import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import type { DocumentDefinition } from 'vant-flow';
import { BbIcon } from '@baobab/ui-angular';
import { BaobabExtractedSchemaContract, BaobabTreeSettings } from '../../data-access/models/baobab-api.models';
import { NamingRuleComponent } from '../../shared/ui/naming-rule/naming-rule.component';
import { updateSchemaDocumentMetadata } from '../../utils/helpers/vant-schema-runtime.helper';
import { TreeSettingsComponent } from './tree-settings.component';
import { FinalSettingsComponent } from './final-settings.component';

type Settings = Record<string, unknown> & { metadata?: Record<string, unknown> };

/**
 * The document's own settings beside the form builder: record names, tracking, creation, workflows, tree, single and
 * child. Each change is a new design, given back to the page to keep with the rest of the unsaved form.
 */
@Component({
  selector: 'app-document-settings-panel',
  imports: [BbIcon, NamingRuleComponent, TreeSettingsComponent, FinalSettingsComponent],
  host: { class: 'contents' },
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './document-settings-panel.component.html'
})
export class DocumentSettingsPanelComponent {
  /** The design being edited. */
  readonly schema = input<DocumentDefinition | null>(null);
  /** The design as saved: record names keep using a field that was renamed until it is saved. */
  readonly savedSchema = input<unknown>(null);
  readonly contract = input<BaobabExtractedSchemaContract | null>(null);
  readonly documentType = input.required<string>();
  /** The framework's own documents do not allow workflows unless their setting says so. */
  readonly frameworkDocument = input(false);
  readonly schemaChange = output<DocumentDefinition>();
  readonly closed = output<void>();

  private readonly settings = computed(() => (this.schema() ?? null) as Settings | null);

  protected readonly autoname = computed(() => {
    const saved = this.savedSchema() as Record<string, unknown> | null;
    return typeof saved?.['autoname'] === 'string' ? saved['autoname'] : '';
  });
  /** Fields whose value can be in a name. */
  protected readonly namingFields = computed(() => (this.contract()?.fields ?? [])
    .filter(field => field.fieldname && !/table|secret|password|attach|signature|html|json/i.test(field.fieldtype))
    .map(field => ({ value: field.fieldname, label: field.label })));
  protected readonly trackChanges = computed(() => Boolean(this.settings()?.['track_changes']));
  protected readonly trackViews = computed(() => this.flag('track_views'));
  protected readonly readonlyAfterSave = computed(() => this.flag('readonly_after_save'));
  protected readonly userCannotCreate = computed(() => this.flag('user_cannot_create'));
  protected readonly single = computed(() => this.flag('single'));
  protected readonly isChildTable = computed(() => this.flag('is_child_table'));
  /** Its setting, else yes for app documents and no for the framework's own. */
  protected readonly allowWorkflow = computed(() => {
    const value = this.settings()?.metadata?.['allow_workflow'];
    return typeof value === 'boolean' ? value : !this.frameworkDocument();
  });
  protected readonly submittable = computed(() => this.flag('submittable'));
  protected setSubmittable(on: boolean): void {
    const schema = this.schema();
    if (!schema) return;
    this.schemaChange.emit(updateSchemaDocumentMetadata(schema, { submittable: on }));
  }

  /** The tree settings kept in the form's metadata, or null when records do not form a tree. */
  protected readonly tree = computed<BaobabTreeSettings | null>(() => {
    const tree = this.settings()?.metadata?.['tree'] as BaobabTreeSettings | null | undefined;
    return tree?.parent_field ? tree : null;
  });

  /** Sets one setting in the design; a child document stays one once it is. */
  protected set(key: string, value: unknown): void {
    const schema = this.schema();
    if (!schema) return;
    if (key === 'is_child_table' && !value && this.isChildTable()) return;
    this.schemaChange.emit(updateSchemaDocumentMetadata(schema, { [key]: value }));
  }

  private flag(key: string): boolean {
    const settings = this.settings();
    return Boolean(settings?.[key] ?? settings?.metadata?.[key]);
  }
}
