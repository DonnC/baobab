import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, ViewEncapsulation, computed, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { EFConnectableSide, EFConnectionType, FCanvasComponent, FFlowModule } from '@foblex/flow';
import { BbIcon, BbOverlay } from '@baobab/ui-angular';
import { debounceTime, firstValueFrom, of, switchMap, catchError } from 'rxjs';

import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { DESK_ROUTE, APP_ROUTE } from '../../../utils/constants/routes.const';
import {
  APPROVER_KEYS, ApproverRow, CARD_WIDTH, Compiled, GraphNode, MOVE_KEYS, MoveRow, STEP_KEYS, StepRow, Tables,
  cleanRows, deleteStep, insertStep, layout, renameStep
} from './workflow-graph';

interface EditorOptions { roles: string[]; fields: { fieldname: string; label: string; fieldtype: string; options: string | null }[];
  rules: Record<string, string[]>; }
interface Choice { value: string; label: string; }
interface Route { steps: { state: string }[] }

const KINDS = ['Draft', 'Review', 'Corrections', 'Final'];
const OPERATORS = ['=', '!=', '>', '>=', '<', '<=', 'like', 'in', 'is'];
const AFTER = ['Back to whoever returned it', 'Start approval again'];

/**
 * The visual builder for one Workflow record. It draws the workflow's JSON definition and edits the guided tables'
 * rows; the server compiles the rows to JSON on every change and on save. Shipped, published and JSON-edited
 * workflows open read-only. The Workflow form stays the place for the tables and the JSON.
 */
@Component({
  selector: 'app-workflow-builder',
  imports: [FFlowModule, BbIcon, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  // The canvas draws outside Angular's view styles, so its theme is global, loaded only with this page.
  encapsulation: ViewEncapsulation.None,
  templateUrl: './workflow-builder.component.html',
  styleUrl: './workflow-builder.component.scss'
})
export class WorkflowBuilderComponent {
  private readonly http = inject(HttpClient);
  private readonly api = inject(BaobabHttpService);
  private readonly overlay = inject(BbOverlay);
  private readonly canvas = viewChild(FCanvasComponent);

  protected readonly name = inject(ActivatedRoute).snapshot.paramMap.get('name') ?? '';
  protected readonly formLink = ['/', DESK_ROUTE, APP_ROUTE, 'Workflow', this.name];
  protected readonly record = signal<Record<string, unknown> | null>(null);
  protected readonly tables = signal<Tables>({ steps: [], approvers: [], moves: [] });
  protected readonly compiled = signal<Compiled | null>(null);
  private readonly lastGood = signal<Compiled | null>(null);
  protected readonly dirty = signal(false);
  protected readonly saving = signal(false);
  protected readonly selected = signal<string | null>(null);
  protected readonly path = signal<ReadonlySet<string>>(new Set());
  protected readonly tryValues = signal<Record<string, string> | null>(null);
  private readonly options = signal<EditorOptions | null>(null);

  protected readonly kinds = KINDS;
  protected readonly operators = OPERATORS;
  protected readonly afterChoices = AFTER;
  protected readonly cardWidth = CARD_WIDTH;
  protected readonly lineType = EFConnectionType.SEGMENT;
  protected readonly bottom = EFConnectableSide.BOTTOM;
  protected readonly top = EFConnectableSide.TOP;

  protected readonly readOnly = computed(() => {
    const record = this.record();
    return !record || record['status'] !== 'Draft' || !!record['app'] || record['editor'] === 'JSON';
  });
  protected readonly readOnlyReason = computed(() => {
    const record = this.record();
    if (!record) return '';
    if (record['app']) return 'Shipped by an app: open to read only.';
    if (record['status'] !== 'Draft') return `${record['status']}: duplicate it to change it.`;
    if (record['editor'] === 'JSON') return 'Edited as JSON: switch the form to Guided to build it here.';
    return '';
  });
  protected readonly problems = computed(() => this.compiled()?.problems ?? []);
  protected readonly graph = computed(() => {
    const shown = this.compiled()?.definition ? this.compiled()! : this.lastGood();
    return layout(shown?.definition ?? null, shown?.lines ?? [], this.problems());
  });
  protected readonly selectedStep = computed(() => this.tables().steps.find(step => step.step_name === this.selected()) ?? null);
  protected readonly selectedNode = computed(() => this.graph().nodes.find(node => node.name === this.selected()) ?? null);
  protected readonly stepApprovers = computed(() => this.tables().approvers.map((row, index) => ({ row, index })).filter(entry => entry.row.step === this.selected()));
  protected readonly stepMoves = computed(() => this.tables().moves.map((row, index) => ({ row, index })).filter(entry => entry.row.from_steps.includes(this.selected() ?? '')));
  protected readonly stepNames = computed(() => this.tables().steps.map(step => step.step_name).filter(Boolean));
  protected readonly fieldChoices = computed<Choice[]>(() => (this.options()?.fields ?? []).map(field => ({ value: field.fieldname, label: field.label })));
  protected readonly whoChoices = computed<Choice[]>(() => {
    const options = this.options();
    if (!options) return [];
    const people = options.fields.filter(field => field.fieldtype === 'link' && field.options === 'User');
    return [
      { value: 'manager:maker', label: "Manager · the maker's manager" },
      ...options.roles.map(role => ({ value: `role:${role}`, label: `Role · ${role}` })),
      ...people.map(field => ({ value: `field:${field.fieldname}`, label: `Field · ${field.label}` })),
      ...people.map(field => ({ value: `manager:${field.fieldname}`, label: `Manager · of ${field.label}` })),
      ...(options.rules['approvers'] ?? []).map(rule => ({ value: `rule:${rule}`, label: `App rule · ${rule}` }))
    ];
  });
  /** The fields Try it asks for: those the moves' conditions test. */
  protected readonly tryFields = computed(() => [...new Set(this.tables().moves.map(move => move.when_field).filter((name): name is string => !!name))]
    .map(name => ({ name, label: this.options()?.fields.find(field => field.fieldname === name)?.label ?? name })));

  constructor() {
    void this.load();
    toObservable(this.tables).pipe(
      debounceTime(250),
      switchMap(tables => this.record() ? this.compile(tables) : of(null)),
      takeUntilDestroyed()
    ).subscribe(result => {
      if (!result) return;
      const first = !this.lastGood();
      this.compiled.set(result);
      if (result.definition) this.lastGood.set(result);
      // The cards exist only after this render; fit once they do.
      if (first && result.definition) setTimeout(() => this.fit(), 120);
    });
  }

  private async load(): Promise<void> {
    const record = await firstValueFrom(this.api.getDocument('Workflow', this.name)) as unknown as Record<string, unknown>;
    this.record.set(record);
    const document = String(record['document_type'] ?? '');
    firstValueFrom(this.http.get<EditorOptions>('/api/workflow/editor/options', { params: document ? { document } : {} }))
      .then(options => this.options.set(options)).catch(() => undefined);
    this.tables.set({
      steps: cleanRows<StepRow>(record['steps'], STEP_KEYS),
      approvers: cleanRows<ApproverRow>(record['approvers'], APPROVER_KEYS),
      moves: cleanRows<MoveRow>(record['moves'], MOVE_KEYS)
    });
    this.dirty.set(false);
  }

  private compile(tables: Tables) {
    const record = this.record()!;
    const given = this.readOnly() ? parseJson(record['definition']) : null;
    return this.http.post<Compiled>('/api/workflow/editor/compile', {
      workflow_name: record['workflow_name'], document_type: record['document_type'], description: record['description'],
      ...(given ? { definition: given } : tables)
    }).pipe(catchError(() => of(null)));
  }

  /** Fits the workflow on screen once its cards exist. */
  protected fit(): void {
    requestAnimationFrame(() => this.canvas()?.fitToScreen({ x: 120, y: 120 }, false, false, 1));
  }

  protected edit(change: (tables: Tables) => Tables): void {
    if (this.readOnly()) return;
    this.tables.update(change);
    this.dirty.set(true);
    this.path.set(new Set());
  }

  protected select(node: GraphNode): void {
    this.selected.set(this.selected() === node.name ? null : node.name);
  }

  protected addAfter(node: GraphNode, event?: Event): void {
    event?.stopPropagation();
    const lines = (this.compiled() ?? this.lastGood())?.lines ?? [];
    this.edit(tables => insertStep(tables, node.name, lines));
  }

  protected rename(from: string, to: string): void {
    const name = to.trim();
    if (!name || name === from) return;
    if (this.stepNames().includes(name)) {
      this.overlay.showInfo('Name taken', `There is already a step called ${name}.`);
      return;
    }
    this.edit(tables => renameStep(tables, from, name));
    this.selected.set(name);
  }

  protected setStep(field: keyof StepRow, value: unknown): void {
    const name = this.selected();
    this.edit(tables => ({ ...tables, steps: tables.steps.map(step => step.step_name === name ? { ...step, [field]: value } : step) }));
  }

  protected removeStep(): void {
    const name = this.selected();
    if (!name) return;
    this.overlay.confirm(`Delete the step ${name}? Moves into it go where it went.`, 'Delete step').subscribe(confirmed => {
      if (!confirmed) return;
      this.edit(tables => deleteStep(tables, name));
      this.selected.set(null);
    });
  }

  protected addApprover(): void {
    const step = this.selected();
    if (step) this.edit(tables => ({ ...tables, approvers: [...tables.approvers, { step, who: '', how_many: '1' }] }));
  }

  protected setApprover(index: number, field: keyof ApproverRow, value: unknown): void {
    this.edit(tables => ({ ...tables, approvers: tables.approvers.map((row, i) => i === index ? { ...row, [field]: value } : row) }));
  }

  protected removeApprover(index: number): void {
    this.edit(tables => ({ ...tables, approvers: tables.approvers.filter((_, i) => i !== index) }));
  }

  protected addMove(): void {
    const from = this.selected();
    if (from) this.edit(tables => ({ ...tables, moves: [...tables.moves, { from_steps: [from], to_step: '', action: 'Approve' }] }));
  }

  protected setMove(index: number, field: keyof MoveRow, value: unknown): void {
    this.edit(tables => ({ ...tables, moves: tables.moves.map((row, i) => i === index ? { ...row, [field]: value } : row) }));
  }

  protected removeMove(index: number): void {
    this.edit(tables => ({ ...tables, moves: tables.moves.filter((_, i) => i !== index) }));
  }

  /** Saves the rows; the server compiles them to the definition, as a save from the form does. */
  async save(): Promise<boolean> {
    if (this.readOnly()) return false;
    this.saving.set(true);
    try {
      const record = this.record()!;
      await firstValueFrom(this.api.updateDocument('Workflow', this.name, { ...this.tables(), editor: 'Guided', version: record['version'] }));
      await this.load();
      this.overlay.showSuccess('Saved', 'The workflow was saved.');
      return true;
    } catch {
      return false; // The request interceptor already said why.
    } finally {
      this.saving.set(false);
    }
  }

  protected startTry(): void {
    this.tryValues.set(Object.fromEntries(this.tryFields().map(field => [field.name, ''])));
  }

  protected setTryValue(name: string, value: string): void {
    this.tryValues.update(values => ({ ...(values ?? {}), [name]: value }));
  }

  /** Walks the saved workflow with the given values and lights the path; saves unsaved changes first. */
  protected async runTry(): Promise<void> {
    if (this.dirty() && !(await this.save())) return;
    const values = Object.fromEntries(Object.entries(this.tryValues() ?? {}).filter(([, value]) => value !== '')
      .map(([key, value]) => [key, Number.isNaN(Number(value)) ? value : Number(value)]));
    try {
      const route = await firstValueFrom(this.http.post<Route>(`/api/workflow/editor/${encodeURIComponent(this.name)}/try`, values));
      this.path.set(new Set(route.steps.map(step => step.state)));
      this.tryValues.set(null);
    } catch {
      // The request interceptor already said why.
    }
  }

  protected badgeIcon(decision: string): string {
    return decision === 'reject' ? '✕' : decision === 'return' ? '↩' : '→';
  }

  protected hasChoice(value: string): boolean {
    return this.whoChoices().some(choice => choice.value === value);
  }

  protected checked(value: unknown): boolean {
    return value === true || value === 1 || value === '1';
  }

  protected value(event: Event): string {
    return (event.target as HTMLInputElement).value;
  }
}

function parseJson(value: unknown): unknown {
  if (typeof value !== 'string' || !value.trim()) return value ?? null;
  try { return JSON.parse(value); } catch { return null; }
}
