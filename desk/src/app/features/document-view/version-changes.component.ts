import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { BbDatetime, BbIcon } from '@baobab/ui-angular';
import { DESK_ROUTE } from '../../utils/constants/routes.const';
import { CLIENT_SCRIPT_DOCUMENT_TYPE, CLIENT_SCRIPT_SCRIPT_FIELD } from '../../utils/constants/document-fields.const';
import {
  buildCodeDiff,
  CodeDiffLine,
  formatVersionChangeValue,
  normalizeVersionChangesPayload
} from '../../utils/helpers/version-changes.helper';

interface VersionChange { field: string; oldValue: unknown; newValue: unknown }

/** A Version record shown as what changed, field by field, with a code diff for client scripts. */
@Component({
  selector: 'app-version-changes',
  imports: [RouterLink, BbDatetime, BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './version-changes.component.html'
})
export class VersionChangesComponent {
  readonly record = input<Record<string, unknown> | null>(null);
  /** The Desk route segment records of the changed document open under. */
  readonly appRoute = input.required<string>();
  /** Asks the page to show the Version record as a plain form instead. */
  readonly showForm = output<void>();

  protected readonly changes = computed<VersionChange[]>(() => {
    const record = this.record();
    const payload = record?.['changes'] ?? record?.['Changes'] ?? record?.['CHANGES'];
    return normalizeVersionChangesPayload(payload).map(change => ({ field: change.field, oldValue: change.oldValue, newValue: change.newValue }));
  });

  protected readonly author = computed(() => {
    const record = this.record();
    const author = record?.['changed_by'] ?? record?.['modified_by'] ?? record?.['created_by'];
    return author === null || author === undefined || author === '' ? 'Unknown' : String(author);
  });

  protected readonly timestamp = computed(() => {
    const record = this.record();
    return String(record?.['created_at'] ?? record?.['createdAt'] ?? record?.['created_on'] ?? record?.['creation']
      ?? record?.['modified_at'] ?? record?.['updated_at'] ?? '');
  });

  protected readonly documentLink = computed<string[] | null>(() => {
    const documentType = this.raw('ref_type');
    const name = this.raw('ref_id');
    return documentType && name ? ['/', DESK_ROUTE, this.appRoute(), documentType, name] : null;
  });

  protected metaValue(key: string): string {
    const value = this.record()?.[key];
    return value === null || value === undefined ? 'Not set' : String(value);
  }

  protected splitDiff(value: unknown): string[] {
    return formatVersionChangeValue(value).split(/\r?\n/);
  }

  protected isClientScriptCodeChange(change: { field: string }): boolean {
    return this.raw('ref_type') === CLIENT_SCRIPT_DOCUMENT_TYPE && change.field === CLIENT_SCRIPT_SCRIPT_FIELD;
  }

  protected codeDiffLines(change: { oldValue: unknown; newValue: unknown }): CodeDiffLine[] {
    return buildCodeDiff(change.oldValue, change.newValue);
  }

  protected codeDiffPrefix(line: CodeDiffLine): string {
    return line.type === 'added' ? '+' : line.type === 'removed' ? '-' : ' ';
  }

  private raw(key: string): string | null {
    const value = this.record()?.[key];
    return value === null || value === undefined || value === '' ? null : String(value);
  }
}
