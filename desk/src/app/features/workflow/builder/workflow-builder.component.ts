import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, ElementRef, ViewEncapsulation, computed, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { NgTemplateOutlet } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { EFConnectableSide, EFConnectionType, FCanvasComponent, FCreateConnectionEvent, FFlowModule, FMoveNodesEvent, FSelectionChangeEvent, FZoomDirective,
  FConnectionWaypointsChangedEvent, FReassignConnectionEvent } from '@foblex/flow';
import { BbIcon, BbOverlay } from '@baobab/ui-angular';
import { debounceTime, firstValueFrom, of, switchMap, catchError } from 'rxjs';

import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { ResizablePanelDirective } from '../../../shared/ui/resizable/resizable-panel.directive';
import { DESK_ROUTE, APP_ROUTE } from '../../../utils/constants/routes.const';
import {
  APPROVER_KEYS, ApproverRow, CARD_WIDTH, Compiled, GraphEdge, GraphNode, MOVE_KEYS, MoveRow, Positions, STEP_KEYS, StepRow, Tables,
  addLine, cleanRows, deleteLine, deleteStep, insertStep, layout, renameStep, summary, Bends, lineKey, sideOf } from './workflow-graph';
import { Handle, Point, bendIndex, handlesOf, nearBend, toCanvas, zoomOf } from './line-bend';
import { WorkflowCanvasTheme } from './workflow-canvas-theme.component';

interface EditorOptions { roles: string[]; fields: { fieldname: string; label: string; fieldtype: string; options: string | null }[];
  rules: Record<string, string[]>; rule_help?: Record<string, { label: string; description: string }>; }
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
  imports: [FFlowModule, BbIcon, RouterLink, ResizablePanelDirective, NgTemplateOutlet, WorkflowCanvasTheme],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class.wb-read-only]': 'readOnly()', '(document:keydown)': 'keys($event)', '(window:beforeunload)': 'beforeUnload($event)', '(document:click)': 'menuFor.set(null)' },
  // The canvas draws outside Angular's view styles, so its theme is global, loaded only with this page.
  encapsulation: ViewEncapsulation.None,
  templateUrl: './workflow-builder.component.html',
  styleUrl: './workflow-builder.component.scss'
})
export class WorkflowBuilderComponent {
  private readonly http = inject(HttpClient);
  private readonly api = inject(BaobabHttpService);
  private readonly overlay = inject(BbOverlay);
  private readonly router = inject(Router);
  private readonly canvas = viewChild(FCanvasComponent);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly zoom = viewChild(FZoomDirective);
  /** Earlier and undone versions of the tables and positions, for Undo and Redo; at most 50 each. */
  private readonly undoStack = signal<{ tables: Tables; positions: Positions; bends: Bends }[]>([]);
  private readonly redoStack = signal<{ tables: Tables; positions: Positions; bends: Bends }[]>([]);
  protected readonly canUndo = computed(() => this.undoStack().length > 0);
  protected readonly canRedo = computed(() => this.redoStack().length > 0);
  /** The card whose + menu is open. */
  protected readonly menuFor = signal<string | null>(null);

  protected readonly name = inject(ActivatedRoute).snapshot.paramMap.get('name') ?? '';
  protected readonly formLink = ['/', DESK_ROUTE, APP_ROUTE, 'Workflow', this.name];
  protected readonly record = signal<Record<string, unknown> | null>(null);
  protected readonly tables = signal<Tables>({ steps: [], approvers: [], moves: [] });
  protected readonly compiled = signal<Compiled | null>(null);
  private readonly lastGood = signal<Compiled | null>(null);
  /** What was last loaded or saved, to tell unsaved changes from an undo back to the saved state. */
  private readonly saved = signal('');
  protected readonly dirty = computed(() => !this.readOnly() && this.record() !== null && this.saved() !== this.snapshot());
  protected readonly saving = signal(false);
  protected readonly selected = signal<string | null>(null);
  /** The line picked on the canvas: one button from one step to another. */
  protected readonly selectedLine = signal<GraphEdge | null>(null);
  /** The button opened for editing in the side panel, by its row in the Moves table. */
  protected readonly openMove = signal<number | null>(null);
  /** Where people dragged steps, by step name; steps not dragged keep the worked-out place. */
  protected readonly positions = signal<Positions>({});
  /** Lines someone bent or moved to another side of a card; saved with the places in the Layout field. */
  protected readonly bends = signal<Bends>({});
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
  protected readonly left = EFConnectableSide.LEFT;
  /** The same plain choices as the Steps and Approvers tables; the server stores them as 3d, 4h. */
  protected readonly dueTimes = ['30 minutes', '1 hour', '2 hours', '4 hours', '8 hours', '1 day', '2 days', '3 days', '5 days', '1 week', '2 weeks', '30 days'];
  protected readonly remindTimes = ['15 minutes', '30 minutes', '1 hour', '2 hours', '4 hours', '8 hours', '1 day', '2 days'];
  protected readonly howMany = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '10', 'all', '51%', '67%', '75%'];
  protected readonly right = EFConnectableSide.RIGHT;

  protected readonly readOnly = computed(() => {
    const record = this.record();
    return !record || record['status'] !== 'Draft' || !!record['app'] || record['editor'] === 'JSON';
  });
  protected readonly readOnlyReason = computed(() => {
    const record = this.record();
    if (!record) return '';
    if (record['app']) return 'Shipped by an app: use Edit a copy to change it.';
    if (record['status'] !== 'Draft') return `${record['status']}: use Edit a copy to change it.`;
    if (record['editor'] === 'JSON') return 'Edited as JSON: switch the form to Guided to build it here.';
    return '';
  });
  /** Published, disabled and shipped workflows change through a draft copy. */
  protected readonly canCopy = computed(() => {
    const record = this.record();
    return !!record && (record['status'] !== 'Draft' || !!record['app']);
  });
  protected readonly copying = signal(false);

  /** Makes this person's draft of the next version, with the same name, steps and layout, and opens it here. */
  protected async editCopy(): Promise<void> {
    const record = this.record();
    if (!record || this.copying()) return;
    this.copying.set(true);
    const json = record['editor'] === 'JSON';
    const payload: Record<string, unknown> = {
      workflow_name: record['workflow_name'], document_type: record['document_type'], description: record['description'] ?? null,
      status: 'Draft', editor: record['editor'] ?? 'Guided', layout: record['layout'] ?? null,
      ...(json ? { definition: record['definition'] } : {
        steps: cleanRows<StepRow>(record['steps'], STEP_KEYS), approvers: cleanRows<ApproverRow>(record['approvers'], APPROVER_KEYS),
        moves: cleanRows<MoveRow>(record['moves'], MOVE_KEYS)
      })
    };
    try {
      const copy = await firstValueFrom(this.api.createDocument('Workflow', payload)) as unknown as Record<string, unknown>;
      const target = ['/', DESK_ROUTE, 'workflows', 'builder', String(copy['name'] ?? copy['id'])];
      // The builder reads its workflow once, so open the copy as a fresh page.
      await this.router.navigateByUrl('/', { skipLocationChange: true });
      await this.router.navigate(target);
    } catch (failure) {
      this.overlay.showError('Could not copy', (failure as { error?: { detail?: string } })?.error?.detail ?? 'Try again.');
    } finally {
      this.copying.set(false);
    }
  }

  protected readonly problems = computed(() => this.compiled()?.problems ?? []);
  /** Allowed but probably mistakes: shown apart from problems, and never blocking. */
  protected readonly warnings = computed(() => this.compiled()?.warnings ?? this.lastGood()?.warnings ?? []);
  private readonly words = computed(() => this.compiled()?.words ?? this.lastGood()?.words ?? []);
  protected readonly graph = computed(() => {
    const shown = this.compiled()?.definition ? this.compiled()! : this.lastGood();
    return layout(shown?.definition ?? null, shown?.lines ?? [], this.problems(), this.positions(), this.bends(), this.warnings());
  });
  /** The server's sentence for the picked step, without the step name it starts with; the local one until it answers. */
  protected readonly selectedSummary = computed(() => {
    const node = this.selectedNode();
    if (!node) return '';
    const says = this.words().find(step => step.name === node.name)?.says;
    return says ? says.slice(says.indexOf(':') + 1).trim().replace(/^./, first => first.toUpperCase()) : summary(node);
  });
  protected readonly lineMove = computed(() => {
    const line = this.selectedLine();
    if (!line) return null;
    const index = this.tables().moves.findIndex(move => move.from_steps.includes(line.fromStep) && move.to_step === line.toStep && move.action === line.action);
    return index < 0 ? null : { index, row: this.tables().moves[index] };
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
  protected readonly outcomes = ['Approved', 'Rejected'];
  /** The extra field conditions a button can have, all of which must hold. */
  protected readonly andSuffixes = ['_2', '_3'];

  /** Installed app rules of one kind (conditions, checks, scopes), shown by their label. */
  protected ruleChoices(kind: string): Choice[] {
    const options = this.options();
    return (options?.rules[kind] ?? []).map(rule => ({ value: rule, label: options?.rule_help?.[rule]?.label || rule }));
  }

  /** The fields Try it asks for: those the moves' conditions test. */
  protected readonly tryFields = computed(() => [...new Set(this.tables().moves
    .flatMap(move => ['', '_2', '_3'].map(suffix => move[`when_field${suffix}`] as string | undefined)).filter((name): name is string => !!name))]
    .map(name => ({ name, label: this.options()?.fields.find(field => field.fieldname === name)?.label ?? name })));

  constructor() {
    void this.load();
    // Capturing, so a press on a line bends it before the canvas reads it as a pan.
    this.host.nativeElement.addEventListener('pointerdown', event => this.grabLine(event), { capture: true });
    this.host.nativeElement.addEventListener('pointerover', event => this.hoverLine(event));
    this.host.nativeElement.addEventListener('pointerout', event => this.leaveLine(event));
    this.host.nativeElement.addEventListener('wheel', () => this.lineHandles.set([]), { passive: true });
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
    const saved = parseLayout(record['layout']);
    this.positions.set(saved.steps);
    this.bends.set(saved.lines);
    this.tables.set({
      steps: cleanRows<StepRow>(record['steps'], STEP_KEYS),
      approvers: cleanRows<ApproverRow>(record['approvers'], APPROVER_KEYS),
      moves: cleanRows<MoveRow>(record['moves'], MOVE_KEYS)
    });
    this.saved.set(this.snapshot());
    void this.namePeople();
  }

  /** People saved from the form are kept by their user id; show their names instead, in one request. */
  private async namePeople(): Promise<void> {
    const { steps, approvers } = this.tables();
    const ids = [...new Set([...steps.map(step => step.escalate_person), ...approvers.map(row => row.person)]
      .filter((person): person is string => typeof person === 'string' && !!person && !person.includes('@')))];
    if (!ids.length) return;
    const titles = await firstValueFrom(this.http.get<Record<string, string>>('/api/core/document/User/titles', { params: { ids: ids.join(',') } }))
      .catch(() => ({} as Record<string, string>));
    this.people.set(titles);
  }

  /** The tables and layout as one comparable value. */
  private snapshot(): string {
    return JSON.stringify([this.tables(), this.positions(), this.bends()]);
  }

  /** Asks before leaving with unsaved changes; used by the route and the browser's own warning. */
  async canLeave(): Promise<boolean> {
    if (!this.dirty()) return true;
    return firstValueFrom(this.overlay.confirm('Leave without saving? Your changes to this workflow will be lost.', 'Unsaved changes'));
  }

  protected beforeUnload(event: BeforeUnloadEvent): void {
    if (this.dirty()) event.preventDefault();
  }

  private compile(tables: Tables) {
    const record = this.record()!;
    const given = this.readOnly() ? parseJson(record['definition']) : null;
    return this.http.post<Compiled>('/api/workflow/editor/compile', {
      workflow_name: record['workflow_name'], document_type: record['document_type'], description: record['description'],
      ...(given ? { definition: given } : tables)
    }).pipe(catchError((failure: { error?: { detail?: string } }) =>
      // Say why nothing can be drawn (such as a document type that was removed) rather than show an empty canvas.
      of({ definition: null, lines: [], problems: [failure?.error?.detail ?? 'The workflow could not be read. Open its form to check it.'] } as Compiled)));
  }

  /** Fits the workflow on screen once its cards exist. */
  protected fit(): void {
    requestAnimationFrame(() => this.canvas()?.fitToScreen({ x: 120, y: 120 }, false, false, 1));
  }

  protected edit(change: (tables: Tables) => Tables): void {
    if (this.readOnly()) return;
    this.remember();
    this.tables.update(change);
    this.path.set(new Set());
  }

  protected select(node: GraphNode): void {
    this.selectedLine.set(null);
    this.openMove.set(null);
    this.selected.set(node.name);
  }

  protected closePanel(): void {
    this.selected.set(null);
    this.selectedLine.set(null);
    this.openMove.set(null);
  }

  private remember(): void {
    this.undoStack.update(stack => [...stack.slice(-49), { tables: this.tables(), positions: this.positions(), bends: this.bends() }]);
    this.redoStack.set([]);
  }

  protected undo(): void {
    const last = this.undoStack().at(-1);
    if (!last) return;
    this.redoStack.update(stack => [...stack, { tables: this.tables(), positions: this.positions(), bends: this.bends() }]);
    this.undoStack.update(stack => stack.slice(0, -1));
    this.restore(last);
  }

  protected redo(): void {
    const next = this.redoStack().at(-1);
    if (!next) return;
    this.undoStack.update(stack => [...stack, { tables: this.tables(), positions: this.positions(), bends: this.bends() }]);
    this.redoStack.update(stack => stack.slice(0, -1));
    this.restore(next);
  }

  private restore(state: { tables: Tables; positions: Positions; bends: Bends }): void {
    this.tables.set(state.tables);
    this.positions.set(state.positions);
    this.bends.set(state.bends);
    this.selectedLine.set(null);
    if (this.selected() && !state.tables.steps.some(step => step.step_name === this.selected())) this.selected.set(null);
  }

  /** Ctrl or Cmd with Z undoes, with Shift (or Y) redoes; not while typing in the panel. */
  protected keys(event: KeyboardEvent): void {
    if (!(event.ctrlKey || event.metaKey) || (event.target as HTMLElement).closest('input, select, textarea')) return;
    const key = event.key.toLowerCase();
    if (key === 'z' && !event.shiftKey) { event.preventDefault(); this.undo(); }
    else if ((key === 'z' && event.shiftKey) || key === 'y') { event.preventDefault(); this.redo(); }
  }

  protected zoomIn(): void { this.zoom()?.zoomIn(); }
  protected zoomOut(): void { this.zoom()?.zoomOut(); }

  protected toggleMenu(node: GraphNode, event: Event): void {
    event.stopPropagation();
    this.menuFor.set(this.menuFor() === node.name ? null : node.name);
  }

  /** From a card's + menu: a new button on this step, opened for editing. */
  protected addButtonTo(node: GraphNode, event: Event): void {
    event.stopPropagation();
    this.menuFor.set(null);
    this.select(node);
    this.addMove();
  }

  /** Keeps where a step was dragged; only drafts save it, others just move on screen. */
  protected moved(event: FMoveNodesEvent): void {
    const names = new Map(this.graph().nodes.map(node => [node.id, node.name]));
    const next = { ...this.positions() };
    for (const node of event.nodes) {
      const name = names.get(node.id);
      if (name) next[name] = { x: Math.round(node.position.x), y: Math.round(node.position.y) };
    }
    if (!this.readOnly()) this.remember();
    this.positions.set(next);
  }

  /** Puts every step back where the builder would place it. */
  protected tidy(): void {
    if (!this.readOnly()) this.remember();
    this.positions.set({});
    this.bends.set({});
    this.fit();
  }

  protected selectionChanged(event: FSelectionChangeEvent): void {
    const line = this.graph().edges.find(edge => edge.id === event.connectionIds[0]) ?? null;
    if (!line) return;
    this.selected.set(null);
    this.selectedLine.set(line);
  }

  /** Joining two cards adds a button from the first step to the second. */
  protected connect(event: FCreateConnectionEvent): void {
    if (!event.targetId) return;
    const names = new Map(this.graph().nodes.map(node => [node.id, node.name]));
    const from = names.get(event.sourceId.replace(/-out$/, ''));
    const to = names.get(event.targetId.replace(/-in$/, ''));
    if (from && to) this.edit(tables => addLine(tables, from, to));
  }

  /** The Delete key on a picked line asks first; the panel's button is already a deliberate choice. */
  protected deleteKey(): void {
    const line = this.selectedLine();
    if (!line || this.readOnly()) return;
    this.overlay.confirm(`Delete the button ${line.action} from ${line.fromStep} to ${line.toStep}?`, 'Delete button')
      .subscribe(confirmed => { if (confirmed) this.removeLine(); });
  }

  protected removeLine(): void {
    const line = this.selectedLine();
    if (!line) return;
    this.edit(tables => deleteLine(tables, line.fromStep, line.toStep, line.action));
    this.selectedLine.set(null);
  }

  /** The server's sentence for a button: "When an approver presses Reject, giving a reason, it ends as Rejected." */
  protected says(from: string, action: string, to: string): string {
    return this.words().find(step => step.name === from)?.moves.find(move => move.action === action && move.to === to)?.says ?? '';
  }

  /**
   * Pressing a line and dragging bends it there: near a bend point it moves that point, elsewhere it adds one. A press
   * without a drag picks the line. Only drafts change; the ends keep their own handles for re-attaching.
   */
  /** Handles drawn over the hovered line, in pixels from the top left of the canvas area. */
  protected readonly lineHandles = signal<Handle[]>([]);
  private hoveredLine: Element | null = null;

  private hoverLine(event: PointerEvent): void {
    if (this.readOnly()) return;
    const line = (event.target as Element | null)?.closest?.('f-connection');
    if (!line || line === this.hoveredLine) return;
    this.hoveredLine = line;
    this.drawHandles(line);
  }

  private leaveLine(event: PointerEvent): void {
    if (!this.hoveredLine || this.dragging) return;
    const into = event.relatedTarget as Node | null;
    if (into && this.hoveredLine.contains(into)) return;
    this.hoveredLine = null;
    this.lineHandles.set([]);
  }

  private dragging = false;

  /** Samples the drawn line and marks the middle of each straight run and each corner, so it reads as movable. */
  private drawHandles(line: Element): void {
    const path = line.querySelector<SVGPathElement>('path.f-connection-path');
    const body = this.host.nativeElement.querySelector('.wb-body');
    const matrix = path?.getScreenCTM();
    if (!path || !body || !matrix) { this.lineHandles.set([]); return; }
    const box = body.getBoundingClientRect();
    const length = path.getTotalLength();
    const samples: Point[] = [];
    for (let at = 0; at <= length; at += 3) {
      const point = path.getPointAtLength(at);
      samples.push({ x: point.x * matrix.a + point.y * matrix.c + matrix.e - box.left, y: point.x * matrix.b + point.y * matrix.d + matrix.f - box.top });
    }
    // A handle never covers a button's name on a line.
    const labels = [...this.host.nativeElement.querySelectorAll('.wb-line-label')].map(label => label.getBoundingClientRect());
    const onLabel = (handle: Handle) => labels.some(r => handle.x + box.left >= r.left - 4 && handle.x + box.left <= r.right + 4
      && handle.y + box.top >= r.top - 4 && handle.y + box.top <= r.bottom + 4);
    this.lineHandles.set(handlesOf(samples, 24 * (matrix.a || 1)).filter(handle => !onLabel(handle)));
  }

  private grabLine(down: PointerEvent): void {
    const target = down.target as Element | null;
    const hit = target?.closest?.('.f-connection-selection, .f-connection-path, .wb-line-label');
    const element = hit?.closest('f-connection');
    const edge = this.graph().edges.find(line => line.id === element?.id);
    const flow = this.host.nativeElement.querySelector('f-flow');
    const canvas = flow?.querySelector('f-canvas');
    if (!edge || !element || !flow || !canvas || down.button !== 0) return;
    down.stopPropagation();
    down.preventDefault();
    const path = element.querySelector<SVGPathElement>('path.f-connection-path');
    const key = lineKey(edge.fromStep, edge.action, edge.toStep);
    const begin = toCanvas(flow, canvas, down.clientX, down.clientY);
    let points: Point[] = [...(edge.waypoints ?? [])];
    let index = -1;
    const move = (event: PointerEvent) => {
      if (this.readOnly()) return;
      if (index < 0) {
        if (Math.hypot(event.clientX - down.clientX, event.clientY - down.clientY) < 4 || !path) return;
        this.remember();
        index = nearBend(points, begin, 12 / zoomOf(canvas));
        if (index < 0) {
          const start = path.getPointAtLength(0), end = path.getPointAtLength(path.getTotalLength());
          index = bendIndex(start, points, end, begin);
          points.splice(index, 0, begin);
        }
      }
      const at = toCanvas(flow, canvas, event.clientX, event.clientY);
      points = points.map((point, i) => i === index ? { x: Math.round(at.x), y: Math.round(at.y) } : point);
      this.bends.update(all => ({ ...all, [key]: { ...all[key], points } }));
      this.dragging = true;
      requestAnimationFrame(() => this.drawHandles(element));
    };
    const up = () => {
      window.removeEventListener('pointermove', move);
      this.dragging = false;
      requestAnimationFrame(() => this.hoveredLine === element ? this.drawHandles(element) : this.lineHandles.set([]));
      if (index >= 0) return;
      this.selected.set(null);
      this.selectedLine.set(edge);
    };
    window.addEventListener('pointermove', move);
    window.addEventListener('pointerup', up, { once: true });
  }

  /** Takes the bends out of the picked line, so it runs straight again. */
  protected straighten(): void {
    const line = this.selectedLine();
    if (!line || this.readOnly()) return;
    const key = lineKey(line.fromStep, line.action, line.toStep);
    if (!this.bends()[key]?.points?.length) return;
    this.remember();
    this.bends.update(all => ({ ...all, [key]: { ...all[key], points: [] } }));
  }

  /** A line bent by dragging its middle: kept per button, saved on drafts. */
  protected bent(event: FConnectionWaypointsChangedEvent): void {
    const edge = this.graph().edges.find(line => line.id === event.connectionId);
    if (!edge || this.readOnly()) return;
    this.remember();
    const key = lineKey(edge.fromStep, edge.action, edge.toStep);
    this.bends.update(all => ({ ...all, [key]: { ...all[key], points: event.waypoints.map(point => ({ x: Math.round(point.x), y: Math.round(point.y) })) } }));
  }

  /**
   * A line's end dragged to another dot: on the same card it only changes the side the line uses; on another card it
   * changes the button itself, so it goes to (or comes from) that step instead.
   */
  protected reattached(event: FReassignConnectionEvent): void {
    const edge = this.graph().edges.find(line => line.id === event.connectionId);
    const target = event.endpoint === 'target';
    const next = target ? event.nextTargetId : event.nextSourceId;
    if (!edge || !next || this.readOnly()) return;
    const nodeId = next.slice(0, next.indexOf('-'));
    const step = this.graph().nodes.find(node => node.id === nodeId)?.name;
    if (!step) return;
    const key = lineKey(edge.fromStep, edge.action, edge.toStep);
    const same = target ? step === edge.toStep : step === edge.fromStep;
    if (same) {
      this.remember();
      this.bends.update(all => ({ ...all, [key]: { ...all[key], [target ? 'target' : 'source']: sideOf(next) } }));
      return;
    }
    this.edit(tables => ({ ...tables, moves: tables.moves.flatMap(move => {
      if (move.action !== edge.action || move.to_step !== edge.toStep || !move.from_steps.includes(edge.fromStep)) return [move];
      const rest = move.from_steps.filter(name => name !== edge.fromStep);
      const moved = target ? { ...move, from_steps: [edge.fromStep], to_step: step } : { ...move, from_steps: [step] };
      return rest.length ? [{ ...move, from_steps: rest }, moved] : [moved];
    }) }));
    this.bends.update(({ [key]: _gone, ...rest }) => rest);
    this.selectedLine.set(null);
  }

  protected moveSummary(row: MoveRow): string {
    const tags = [this.checked(row.needs_reason) ? 'asks for a reason' : '', this.checked(row.only_maker) ? 'only the person who started it' : '',
      row.when_field ? `shown only when ${this.fieldLabel(row.when_field)} ${row.when_operator || '='} ${row.when_value ?? ''}` : ''].filter(Boolean);
    return tags.join(' · ');
  }

  protected addAfter(node: GraphNode, event?: Event): void {
    event?.stopPropagation();
    this.menuFor.set(null);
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
    const { [from]: place, ...rest } = this.positions();
    if (place) this.positions.set({ ...rest, [name]: place });
    this.selected.set(name);
  }

  protected setStep(field: keyof StepRow, value: unknown): void {
    const name = this.selected();
    // A step turned into an end step gets a first guess at how it ends, which the person sees and can change.
    const guess = (step: StepRow) => field === 'kind' && value === 'Final' && !step.outcome
      ? { outcome: /reject|declin|cancel|denied|withdraw|fail/i.test(step.step_name) ? 'Rejected' : 'Approved' } : {};
    this.edit(tables => ({ ...tables, steps: tables.steps.map(step => step.step_name === name ? { ...step, [field]: value, ...guess(step) } : step) }));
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
    // A role, field, manager or rule and a single person are either-or.
    const other = field === 'who' && value ? { person: '' } : field === 'person' && value ? { who: '' } : {};
    this.edit(tables => ({ ...tables, approvers: tables.approvers.map((row, i) => i === index ? { ...row, [field]: value, ...other } : row) }));
  }

  /** Who else may decide a late step: a role, field, manager or rule, or one person by email; never both. */
  protected setEscalation(who: string, person: string): void {
    const name = this.selected();
    this.edit(tables => ({ ...tables, steps: tables.steps.map(step => step.step_name === name
      ? { ...step, escalate_to: who, escalate_person: who ? '' : person } : step) }));
  }

  /** Names of people kept by user id, keyed by id. */
  protected readonly people = signal<Record<string, string>>({});

  /** A person is stored by email from here, or by their user id from the form, shown by name. */
  protected personShown(person: unknown): string {
    if (typeof person !== 'string' || !person) return '';
    return person.includes('@') ? person : this.people()[person] ?? '';
  }

  protected personHint(_person: unknown): string {
    return 'their email';
  }

  /** The typed person, or the stored one when the box still shows their name unchanged. */
  protected typedPerson(stored: unknown, typed: string): string {
    return typeof stored === 'string' && stored && typed.trim() === this.personShown(stored) ? stored : typed.trim();
  }

  protected removeApprover(index: number): void {
    this.edit(tables => ({ ...tables, approvers: tables.approvers.filter((_, i) => i !== index) }));
  }

  protected addMove(): void {
    const from = this.selected();
    if (!from) return;
    this.edit(tables => ({ ...tables, moves: [...tables.moves, { from_steps: [from], to_step: '', action: '' }] }));
    this.openMove.set(this.tables().moves.length - 1);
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
      await firstValueFrom(this.api.updateDocument('Workflow', this.name, { ...this.tables(), editor: 'Guided', layout: JSON.stringify({ steps: this.positions(), lines: this.bends() }),
        version: record['version'] }));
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

  /** Walks the workflow as it is on screen, saved or not, with the given values and lights the path. Saves nothing. */
  protected async runTry(): Promise<void> {
    const values = Object.fromEntries(Object.entries(this.tryValues() ?? {}).filter(([, value]) => value !== '')
      .map(([key, value]) => [key, typed(this.options()?.fields.find(field => field.fieldname === key)?.fieldtype, value)]));
    const record = this.record()!;
    const given = this.readOnly() ? parseJson(record['definition']) : null;
    try {
      const route = await firstValueFrom(this.http.post<Route>('/api/workflow/editor/try', {
        workflow_name: record['workflow_name'], document_type: record['document_type'], description: record['description'],
        ...(given ? { definition: given } : this.tables()), values
      }));
      this.path.set(new Set(route.steps.map(step => step.state)));
      this.tryValues.set(null);
    } catch {
      // The request interceptor already said why.
    }
  }

  protected badgeIcon(decision: string): string {
    return decision === 'reject' ? '✕' : decision === 'return' ? '↩' : '→';
  }

  protected fieldLabel(name: string): string {
    return this.options()?.fields.find(field => field.fieldname === name)?.label ?? name;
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

/** A Try it value as its field's type: numbers stay numbers, a code like 007 stays text, a tick is 1 or 0. */
export function typed(fieldtype: string | undefined, value: string): unknown {
  const type = (fieldtype ?? '').toLowerCase();
  if (['int', 'float', 'currency', 'percent'].includes(type) && value.trim() !== '' && !Number.isNaN(Number(value))) return Number(value);
  if (type === 'check' || type === 'checkbox') return ['1', 'true', 'yes'].includes(value.trim().toLowerCase()) ? 1 : 0;
  return value;
}

/** The Layout field: { steps, lines } now; an older plain map of step places still reads. */
function parseLayout(value: unknown): { steps: Positions; lines: Bends } {
  const parsed = parseJson(value);
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return { steps: {}, lines: {} };
  const layout = parsed as { steps?: Positions; lines?: Bends };
  if (layout.steps || layout.lines) return { steps: layout.steps ?? {}, lines: layout.lines ?? {} };
  return { steps: parsed as Positions, lines: {} };
}

function parseJson(value: unknown): unknown {
  if (typeof value !== 'string' || !value.trim()) return value ?? null;
  try { return JSON.parse(value); } catch { return null; }
}
