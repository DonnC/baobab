import { Tab, TabList, Tabs } from '@angular/aria/tabs';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { DatePipe, JsonPipe } from '@angular/common';
import { form, FormField, FormRoot } from '@angular/forms/signals';
import { firstValueFrom } from 'rxjs';
import { ActivatedRoute } from '@angular/router';
import { BbIcon } from '@baobab/ui-angular';
import { AutomationDefinition, AutomationOverview, AutomationRun, AutomationService, AutomationSummary, BotDescriptor, runStateClass } from './automation.service';

@Component({
  selector: 'app-automation', imports: [Tab, TabList, Tabs, DatePipe, JsonPipe, FormField, FormRoot, BbIcon],
  templateUrl: './automation.component.html', changeDetection: ChangeDetectionStrategy.OnPush,
  styles: [`@media (max-height: 700px) {
    .stats-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
    .stats-grid article { padding: .5rem; }
    .stats-grid article > p:last-child { display: none; }
    .stats-overview { padding-top: .5rem; padding-bottom: .5rem; }
  }`],
  host: { class: 'flex min-h-0 flex-1 flex-col overflow-hidden' }
})
export class AutomationComponent {
  protected readonly api = inject(AutomationService);
  private readonly route = inject(ActivatedRoute, { optional: true });
  protected readonly overview = signal<AutomationOverview | null>(null);
  protected readonly tab = signal<'runs' | 'bots' | 'workers'>('runs');
  protected readonly detailsOpen = signal(false);
  protected readonly stateFilter = signal('');
  protected readonly workflowFilter = signal('');
  protected readonly states = ['READY','RUNNING','QUIESCING','WAITING','PAUSED','RECONCILING','BLOCKED','COMPLETED','FAILED','STOPPED'];
  protected readonly counters = computed(() => {
    const report = this.overview(), states = report?.states ?? {};
    return [
      { label: 'Total runs', value: report?.total ?? 0, note: `${report?.last24Hours ?? 0} created in 24h`, icon: 'layers' as const },
      { label: 'Running', value: states['RUNNING'] ?? 0, note: 'Executing a step', icon: 'activity' as const },
      { label: 'Waiting / paused', value: (states['WAITING'] ?? 0) + (states['PAUSED'] ?? 0), note: 'Progress safely retained', icon: 'timer' as const },
      { label: 'Needs attention', value: (states['RECONCILING'] ?? 0) + (states['BLOCKED'] ?? 0) + (states['FAILED'] ?? 0), note: 'Review before retrying', icon: 'shield-check' as const },
      { label: 'Completion rate', value: `${Math.round(report?.completionRate ?? 0)}%`, note: 'Completed / terminal runs', icon: 'check' as const },
      { label: 'Connected workers', value: report?.workers.filter(w => w.online).length ?? 0, note: 'External heartbeat within 90s', icon: 'users' as const },
    ];
  });
  protected readonly runs = signal<AutomationSummary[]>([]);
  protected readonly definitions = signal<AutomationDefinition[]>([]);
  protected readonly selected = signal<AutomationRun | null>(null);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly offset = signal(0);
  protected readonly creating = signal(false);
  protected readonly addingBot = signal(false);
  protected readonly bot = form(signal({ descriptor: '', principal: '', runtime: 'python' }),
    { name: 'bot', submission: { action: () => this.registerBot() } });
  protected readonly confirmation = signal<string | null>(null);
  protected readonly start = form(signal({ workflow: '', instanceKey: '', input: '{}' }),
    { name: 'start', submission: { action: () => this.submit() } });
  protected readonly decision = form(signal({ evidence: '', outcome: '', output: '{}' }),
    { name: 'decision', submission: { action: () => this.confirm() } });
  private generation = 0;
  constructor() { effect(onCleanup => {
    if (this.api.access().enabled && this.api.access().read) {
      untracked(() => void this.refresh());
      const timer = window.setInterval(() => {
        if (document.visibilityState === 'visible' && !this.busy() && !this.creating() && !this.confirmation())
          void this.refresh();
      }, 10_000);
      onCleanup(() => window.clearInterval(timer));
    }
    else { this.generation++; this.runs.set([]); this.selected.set(null); this.detailsOpen.set(false); this.overview.set(null); this.definitions.set([]); this.offset.set(0); }
  }); }
  protected async refresh() {
    const generation = ++this.generation;
    this.busy.set(true); this.error.set('');
    try {
      const [runs, definitions, overview] = await Promise.all([firstValueFrom(this.api.list(this.offset(), this.stateFilter(), this.workflowFilter())), firstValueFrom(this.api.definitions()), firstValueFrom(this.api.overview())]);
      if (generation !== this.generation) return;
      this.runs.set(runs); this.definitions.set(definitions); this.overview.set(overview);
      const linked = !this.selected() ? this.route?.snapshot.queryParamMap.get('run') : null;
      const id = this.selected()?.id ?? linked;
      if (id) {
        const detail = await firstValueFrom(this.api.read(id));
        if (generation === this.generation && (!this.selected() || this.selected()?.id === id)) {
          this.selected.set(detail);
          if (linked) this.detailsOpen.set(true);
        }
      }
    } catch (failure) { if (generation === this.generation) this.fail(failure); } finally { if (generation === this.generation) this.busy.set(false); }
  }
  protected async select(id: string) {
    const generation = ++this.generation;
    this.busy.set(true); this.error.set(''); this.confirmation.set(null);
    try {
      const detail = await firstValueFrom(this.api.read(id));
      if (generation !== this.generation) return;
      this.selected.set(detail); this.detailsOpen.set(true);
    } catch (failure) { if (generation === this.generation) this.fail(failure); }
    finally { if (generation === this.generation) this.busy.set(false); }
  }
  protected page(delta: number) { this.offset.update(value => Math.max(0, value + delta * 50)); void this.refresh(); }
  protected async submit() {
    this.busy.set(true); this.error.set('');
    try {
      const definition = this.definitions().find(d => `${d.name}@${d.version}` === this.start.workflow().value());
      if (!definition || !this.start.instanceKey().value().trim()) throw new Error('Choose a workflow and enter a business instance key.');
      const input: unknown = JSON.parse(this.start.input().value());
      if (!input || typeof input !== 'object' || Array.isArray(input)) throw new Error('Input must be a JSON object.');
      this.selected.set(await firstValueFrom(this.api.submit({ workflow: definition.name, version: definition.version, instanceKey: this.start.instanceKey().value().trim(), input })));
      this.creating.set(false); this.offset.set(0); await this.refresh();
      this.detailsOpen.set(true);
    } catch (failure) { this.fail(failure); } finally { this.busy.set(false); }
  }
  /** Reads an rpa.json chosen from disk into the descriptor box, so it can be checked before publishing. */
  protected async loadDescriptor(event: Event) {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (file) this.bot.descriptor().value.set(await file.text());
  }
  protected async registerBot() {
    this.busy.set(true); this.error.set('');
    try {
      let descriptor: unknown;
      try { descriptor = JSON.parse(this.bot.descriptor().value()); } catch { throw new Error('The descriptor must be valid JSON, as in the bot\'s rpa.json.'); }
      if (!descriptor || typeof descriptor !== 'object' || Array.isArray(descriptor)) throw new Error('The descriptor must be a JSON object.');
      if (!this.bot.principal().value().trim()) throw new Error('Enter the worker identity the bot signs in as.');
      await firstValueFrom(this.api.registerBot(descriptor as BotDescriptor, this.bot.principal().value().trim(), this.bot.runtime().value()));
      this.addingBot.set(false); this.bot().value.update(value => ({ ...value, descriptor: '', principal: '' }));
      await this.refresh();
    } catch (failure) { this.fail(failure); } finally { this.busy.set(false); }
  }
  protected request(action: string) { this.confirmation.set(action); this.decision().value.set({ evidence: '', outcome: '', output: '{}' }); }
  protected repairDelivery(id: string) { this.request(`deliveries/${encodeURIComponent(id)}/retry`); }
  protected async confirm() {
    const run = this.selected(), action = this.confirmation();
    if (!run || !action) return;
    if ((['cleanup', 'retry', 'reconcile'].includes(action) || action.startsWith('deliveries/')) && !this.decision.evidence().value().trim()) { this.error.set('Evidence is required.'); return; }
    let body: Record<string, unknown> = {};
    if (action === 'cleanup' || action === 'retry' || action.startsWith('deliveries/')) body = { evidence: this.decision.evidence().value() };
    if (action === 'reconcile') {
      const code = this.decision.outcome().value().trim();
      if (code && !run.definition.nodes[run.node]?.outcomes[code]) { this.error.set('Choose a declared outcome, or leave blank only if no effect is proven.'); return; }
      let output: unknown;
      try { output = JSON.parse(this.decision.output().value()); } catch { this.error.set('Verified output must be valid JSON.'); return; }
      if (!output || typeof output !== 'object' || Array.isArray(output)) { this.error.set('Verified output must be a JSON object.'); return; }
      body = { effectConfirmed: !!code, evidence: this.decision.evidence().value(), result: code ? { status: 'completed', code, output, effect: 'confirmed', checkpoint: {} } : null };
    }
    this.busy.set(true); this.error.set('');
    try {
      this.selected.set(await firstValueFrom(this.api.action(run.id, action, body)));
      this.confirmation.set(null); await this.refresh();
    } catch (failure) { this.fail(failure); } finally { this.busy.set(false); }
  }
  protected terminal(state: string) { return ['COMPLETED', 'FAILED', 'STOPPED'].includes(state); }
  protected filter(state: string, workflow: string) { this.stateFilter.set(state); this.workflowFilter.set(workflow); this.offset.set(0); void this.refresh(); }
  protected runtime(name: string) { return this.overview()?.bots.find(bot => bot.name === name)?.runtime ?? 'unassigned'; }
  protected runtimeLabel(kind: string) { return ({ in_app: 'In-app Java', java: 'External Java', python: 'External Python', external: 'External worker', hybrid: 'Hybrid', unassigned: 'Unassigned' } as Record<string,string>)[kind] ?? kind; }
  protected eventLabel(type: string) { return type.replaceAll('_', ' '); }
  protected eventDetail(detail: string) { return detail === 'waiting:null' ? 'Waiting for the configured signal or timer' : detail; }
  protected steps(definition: AutomationDefinition) {
    const queue = definition.start ? [definition.start] : [];
    const seen = new Set<string>();
    const ordered: { key: string; value: AutomationDefinition['nodes'][string] }[] = [];
    // Follow declared routes instead of depending on JSON map iteration order; loops appear once.
    for (const key of [...queue, ...Object.keys(definition.nodes).sort()]) {
      const visit = [key];
      for (let i = 0; i < visit.length; i++) {
        const name = visit[i], node = definition.nodes[name];
        if (!node || seen.has(name)) continue;
        seen.add(name); ordered.push({ key: name, value: node });
        visit.push(...Object.values(node.outcomes).sort());
      }
    }
    return ordered;
  }
  protected color(state: string) { return runStateClass(state); }
  private fail(failure: unknown) {
    const message = failure as { error?: { detail?: string }; message?: string };
    this.error.set(message.error?.detail ?? message.message ?? 'Automation request failed.');
  }
}
