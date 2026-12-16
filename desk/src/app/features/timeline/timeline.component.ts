import { DatePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, ParamMap, Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';

import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { pageResource } from '../../data-access/api/page-resource';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { StatusBadgeComponent } from '../../shared/ui/status-badge/status-badge.component';
import { APP_ROUTE, DESK_ROUTE, TRACE_ROUTE } from '../../utils/constants/routes.const';
import { AUDIT_EVENT } from '../audit/audit.service';
import { BaobabLinkDataSourceService } from '../document-view/baobab-link-data-source.service';
import { StepFilter, Timeline, TimelineStep, about, lanes, localInput, matches, says, shown } from './timeline.model';

const API = '/api/activity/timeline';
const HOUR = 3_600_000;
const STEP_MS = 1500;
const PEOPLE = 8;

/** What a person did, or what happened to a record, step by step. */
@Component({
  selector: 'app-timeline',
  imports: [DatePipe, RouterLink, IconComponent, StatusBadgeComponent],
  templateUrl: './timeline.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'flex min-h-0 flex-1 flex-col overflow-auto' }
})
export class TimelineComponent {
  private readonly http = inject(HttpClient);
  private readonly links = inject(BaobabLinkDataSourceService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly ranges = [{ hours: 1, label: 'Last hour' }, { hours: 24, label: 'Last 24 hours' }, { hours: 168, label: 'Last 7 days' }];
  readonly filters: Array<{ key: StepFilter; label: string }> = [
    { key: 'all', label: 'All' }, { key: 'changes', label: 'Changes' }, { key: 'denied', label: 'Denied' }, { key: 'failed', label: 'Failed' }
  ];
  readonly speeds = [1, 2, 4];

  readonly person = signal('');
  readonly people = signal<Array<{ name: string; title: string }>>([]);
  /** The record whose timeline this is, when it is not a person's. */
  readonly record = signal<{ type: string; id: string; name: string } | null>(null);
  readonly hours = signal(24);
  readonly from = signal('');
  readonly to = signal('');
  /** What was asked for last. The fields above may have moved on since. */
  private readonly question = signal<Record<string, string> | null>(null);
  private readonly answer = pageResource<Timeline>(() => {
    const params = this.question();
    return params ? { url: API, params, context: silentHttpContext() } : undefined;
  }, {
    failure: ({ status, error }) => status === 403 ? 'You do not have access to timelines.'
      : status === 400 && error?.detail ? error.detail : 'Could not load the timeline. Try again.'
  });
  readonly timeline = this.answer.value;
  readonly busy = this.answer.busy;
  readonly error = this.answer.error;

  readonly filter = signal<StepFilter>('all');
  readonly session = signal('');
  readonly speed = signal(1);
  readonly playing = signal(false);
  private readonly at = signal('');

  readonly steps = computed(() => (this.timeline()?.steps ?? [])
    .filter(step => (!this.session() || step.session === this.session()) && matches(step, this.filter())));
  readonly lanes = computed(() => lanes(this.steps()));
  /** A step that a filter hides gives way to the first one left. */
  readonly index = computed(() => Math.max(0, this.steps().findIndex(step => step.name === this.at())));
  readonly current = computed((): TimelineStep | null => this.steps()[this.index()] ?? null);

  readonly says = says;
  readonly about = about;
  readonly shown = shown;
  readonly traceLink = ['/', DESK_ROUTE, TRACE_ROUTE];
  private timer: ReturnType<typeof setTimeout> | null = null;
  private lookup = 0;

  constructor() {
    this.route.queryParamMap.pipe(takeUntilDestroyed()).subscribe(params => this.open(params));
    inject(DestroyRef).onDestroy(() => this.pause());
  }

  private open(params: ParamMap): void {
    const type = params.get('type'), id = params.get('id');
    this.person.set(params.get('person') ?? '');
    this.record.set(type && id ? { type, id, name: params.get('name') ?? id } : null);
    const from = params.get('from'), to = params.get('to');
    const fixed = !!from && !!to && !Number.isNaN(Date.parse(from)) && !Number.isNaN(Date.parse(to));
    this.hours.set(fixed ? 0 : Number(params.get('hours')) || 24);
    this.from.set(fixed ? from : '');
    this.to.set(fixed ? to : '');
    this.at.set(params.get('at') ?? '');
    this.session.set('');
    this.filter.set('all');
    this.load();
  }

  show(person: string): void {
    const queryParams = {
      person: person.trim() || null, type: this.record()?.type, id: this.record()?.id, name: this.record()?.name,
      ...(this.hours() ? { hours: this.hours() } : { from: this.from(), to: this.to() })
    };
    const address = this.router.createUrlTree([], { relativeTo: this.route, queryParams });
    if (this.router.serializeUrl(address) === this.router.url) this.load(); // The same question again.
    else void this.router.navigateByUrl(address);
  }

  forget(): void {
    this.record.set(null);
    this.show(this.person());
  }

  chooseRange(hours: number): void {
    const { from, to } = this.range();
    this.hours.set(hours);
    this.from.set(hours ? '' : from);
    this.to.set(hours ? '' : to);
  }

  setTime(end: 'from' | 'to', value: string): void {
    const time = new Date(value);
    if (!Number.isNaN(time.getTime())) this[end].set(time.toISOString());
  }

  input(value: string): string {
    return localInput(new Date(value));
  }

  async findPeople(text: string): Promise<void> {
    const lookup = ++this.lookup;
    const found = await this.links.findRecords('User', text, PEOPLE).catch(() => []);
    if (lookup === this.lookup) this.people.set(found);
  }

  load(): void {
    this.pause();
    this.question.set(this.person() || this.record() ? this.query() : null);
  }

  async download(): Promise<void> {
    const file = await firstValueFrom(this.http.get(`${API}.csv`, { params: this.query(), responseType: 'blob' })).catch(() => null);
    if (!file) return; // The error is shown already.
    const url = URL.createObjectURL(file);
    const link = document.createElement('a');
    link.href = url;
    link.download = 'activity.csv';
    link.click();
    URL.revokeObjectURL(url);
  }

  select(index: number): void {
    const step = this.steps()[index];
    if (!step) return;
    this.at.set(step.name);
    this.host.nativeElement.querySelector(`[data-step="${index}"]`)?.scrollIntoView({ block: 'nearest' });
  }

  move(by: number): void {
    this.pause();
    this.select(this.index() + by);
  }

  toggle(): void {
    if (this.playing()) return this.pause();
    if (this.index() === this.steps().length - 1) this.select(0);
    this.playing.set(true);
    this.next();
  }

  pause(): void {
    this.playing.set(false);
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
  }

  private next(): void {
    this.timer = setTimeout(() => {
      if (this.index() >= this.steps().length - 1) return this.pause();
      this.select(this.index() + 1);
      this.next();
    }, STEP_MS / this.speed());
  }

  private range(): { from: string; to: string } {
    if (!this.hours()) return { from: this.from(), to: this.to() };
    const now = Date.now();
    return { from: new Date(now - this.hours() * HOUR).toISOString(), to: new Date(now).toISOString() };
  }

  private query(): Record<string, string> {
    const record = this.record();
    return {
      ...(this.person() ? { person: this.person() } : {}),
      ...(record ? { document_type: record.type, document_id: record.id } : {}),
      ...this.range()
    };
  }

  details(step: TimelineStep): Array<{ name: string; value: string }> {
    return Object.entries(step.details).map(([name, value]) => ({ name: name.replaceAll('_', ' '), value: shown(value) }));
  }

  recordLink(step: TimelineStep): string[] {
    return ['/', DESK_ROUTE, APP_ROUTE, step.documentType ?? '', step.documentId ?? ''];
  }

  eventLink(step: TimelineStep): string[] {
    return ['/', DESK_ROUTE, APP_ROUTE, AUDIT_EVENT, step.name];
  }

  tone(outcome: string): 'danger' | 'warning' | 'success' | 'neutral' {
    return outcome === 'FAILED' ? 'danger' : outcome === 'DENIED' ? 'warning' : outcome === 'COMPLETED' ? 'success' : 'neutral';
  }

  mark(index: number): string {
    const outcome = this.steps()[index].outcome;
    // Shape as well as colour, so a refusal or failure stands out for everyone.
    return outcome === 'FAILED' ? 'rotate-45 bg-destructive' : outcome === 'DENIED' ? 'rotate-45 bg-amber-500' : 'rounded-full bg-brand';
  }
}
