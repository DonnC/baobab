import {
  Component,
  computed,
  signal,
  ViewChild,
  ElementRef,
  OnDestroy,
  OnInit,
  inject,
  ChangeDetectionStrategy,
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { BaobabApi, BaobabApiError, BaobabUser } from '@baobab/portal-sdk';

export interface TaskRow {
  id: string;
  name: string;
  subject: string;
  status: string;
  priority: string;
  dueDate: string | null;
  projectId: string | null;
  projectName: string | null;
  modifiedAt: string | null;
}

/** A portal for a quick look: a few records here, everything else in Desk. */
const TASKS_SHOWN = 8;
const PROJECTS_SHOWN = 6;

interface Overview {
  total: number;
  active: number | null;
  done: number | null;
  blocked: number | null;
  overdue: number | null;
  projects: number;
  generatedAt: string;
}
interface Page {
  items: TaskRow[];
  total: number;
  limit: number;
  offset: number;
}
interface Project {
  id: string;
  name: string;
  project_name: string;
  description?: string;
  status: string;
  start_date?: string;
  end_date?: string;
}
interface TaskDetail {
  name: string;
  subject: string;
  status: string;
  priority: string;
  description?: string;
  due_date?: string;
  created_at?: string;
  modified_at?: string;
  modified_by?: string;
  owner?: string;
  sub_task_items?: { title: string; status?: string }[];
}

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, FormsModule],
  changeDetection: ChangeDetectionStrategy.Eager,
  templateUrl: './app.component.html',
})
export class AppComponent implements OnInit, OnDestroy {
  private router = inject(Router);
  private route = inject(ActivatedRoute);
  @ViewChild('taskDialog') taskDialog!: ElementRef<HTMLDialogElement>;
  @ViewChild('createDialog') createDialog!: ElementRef<HTMLDialogElement>;
  api = new BaobabApi('default');
  user = signal<BaobabUser | null>(null);
  view = signal<'overview' | 'work' | 'projects' | 'inside'>('overview');
  summary = signal<Overview | null>(null);
  page = signal<Page>({ items: [], total: 0, limit: TASKS_SHOWN, offset: 0 });
  projects = signal<Project[]>([]);
  detail = signal<TaskDetail | null>(null);
  loading = signal(false);
  saving = signal(false);
  error = signal('');
  notice = signal('');
  canWrite = signal(false);
  canCreate = signal(false);
  readMs = signal(0);
  writeMs = signal(0);
  completion = computed(() =>
    this.summary()?.total
      ? Math.round((100 * (this.summary()!.done ?? 0)) / this.summary()!.total)
      : 0,
  );
  attention = computed(() =>
    this.page()
      .items.filter((t) => t.status !== 'Done')
      .slice(0, 6),
  );
  initials = computed(() =>
    (this.user()?.displayName || this.user()?.username || 'User')
      .split(/[\s@.]+/)
      .slice(0, 2)
      .map((s) => s[0])
      .join('')
      .toUpperCase(),
  );
  deskUrl =
    ['8080', '4300'].includes(location.port) &&
    (location.hostname === '127.0.0.1' || location.hostname === 'localhost')
      ? 'http://127.0.0.1:4200/desk'
      : this.api.baseUrl + '/desk-ui/desk';
  /** Set when an administrator lets people sign in on Baobab's own page. */
  clientId = signal('');
  username = 'developer@baobab.local';
  password = '';
  tenant = 'default';
  query = '';
  status = '';
  priority = '';
  project = '';
  offset = 0;
  editStatus = '';
  editPriority = '';
  editDescription = '';
  draft = {
    subject: '',
    description: '',
    project: '',
    priority: 'Medium',
    due_date: '',
  };
  readonly statuses = ['Open', 'In Progress', 'Blocked', 'Done'];
  readonly priorities = ['Low', 'Medium', 'High'];
  private epoch = 0;
  private detailEpoch = 0;
  private searchTimer?: ReturnType<typeof setTimeout>;

  async ngOnInit(): Promise<void> {
    try {
      const user = await this.api.finishSignIn();
      if (user) return await this.enter(async () => user);
    } catch (error) {
      this.fail(error);
    }
    // Asked for after a failed sign-in too, so the person can try again.
    try {
      const options = await this.api.request<{ client_id?: string }>(
        '/api/task/portal/sign-in',
      );
      this.clientId.set(options.client_id ?? '');
    } catch (error) {
      this.fail(error);
    }
  }
  async login(): Promise<void> {
    this.api = new BaobabApi(this.tenant.trim());
    await this.enter(() =>
      this.api.login(this.username.trim(), this.password),
    );
  }
  signInWithBaobab(): Promise<void> {
    return this.api.signInWithBaobab({ clientId: this.clientId() });
  }
  private async enter(signIn: () => Promise<BaobabUser>): Promise<void> {
    this.clearWorkspace();
    this.loading.set(true);
    this.error.set('');
    try {
      this.user.set(await signIn());
      this.password = '';
      const system = await this.api.request<{
        security: {
          documents: Record<string, { write: boolean; create: boolean }>;
        };
      }>('/api/system/status');
      const permission = system.security?.documents?.['Task'];
      this.canWrite.set(!!permission?.write);
      this.canCreate.set(!!permission?.create);
      this.projects.set(
        await this.api.request<Project[]>(
          '/api/document/Project?limit=' + PROJECTS_SHOWN + '&offset=0',
        ),
      );
      await this.refresh();
      const linkedTask = this.route.snapshot.queryParamMap.get('task');
      if (linkedTask) await this.openTask(linkedTask);
    } catch (error) {
      this.fail(error);
    } finally {
      this.loading.set(false);
    }
  }
  async logout(): Promise<void> {
    ++this.epoch;
    ++this.detailEpoch;
    this.closeTask();
    this.cancelCreate();
    try {
      await this.api.logout();
    } catch {
      /* Session is cleared locally even if the server is unavailable. */
    }
    this.user.set(null);
    this.summary.set(null);
    this.page.set({ items: [], total: 0, limit: TASKS_SHOWN, offset: 0 });
    this.projects.set([]);
    this.error.set('');
    this.notice.set('');
    this.canWrite.set(false);
    this.canCreate.set(false);
    this.clearWorkspace();
  }
  async refresh(): Promise<void> {
    if (!this.user()) return;
    const epoch = ++this.epoch;
    this.loading.set(true);
    this.error.set('');
    const start = performance.now();
    const params = new URLSearchParams({
      query: this.query,
      status: this.status,
      priority: this.priority,
      limit: String(TASKS_SHOWN),
      offset: String(this.offset),
    });
    if (this.project) params.set('project', this.project);
    try {
      const [summary, page] = await Promise.all([
        this.api.request<Overview>('/api/task/portal/overview'),
        this.api.request<Page>('/api/task/portal/tasks?' + params),
      ]);
      if (epoch !== this.epoch) return;
      this.summary.set(summary);
      this.page.set(page);
      this.readMs.set(Math.round(performance.now() - start));
    } catch (error) {
      if (epoch === this.epoch) this.fail(error);
    } finally {
      if (epoch === this.epoch) this.loading.set(false);
    }
  }
  searchChanged(): void {
    clearTimeout(this.searchTimer);
    this.searchTimer = setTimeout(() => this.filter(), 300);
  }
  filter(): void {
    this.offset = 0;
    void this.refresh();
  }
  resetFilters(): void {
    this.query = '';
    this.status = '';
    this.priority = '';
    this.project = '';
    this.filter();
  }
  navigate(view: 'overview' | 'work' | 'projects' | 'inside'): void {
    this.view.set(view);
    if (view === 'overview') this.resetFilters();
  }
  projectWork(project: Project): void {
    this.view.set('work');
    this.query = '';
    this.status = '';
    this.priority = '';
    this.project = project.id;
    this.filter();
  }
  /** The full, filtered list lives in Desk; the portal only shows the first few tasks. */
  deskTaskList(): string {
    const filters: [string, string, string][] = [];
    if (this.status) filters.push(['status', '=', this.status]);
    if (this.project) filters.push(['project', '=', this.project]);
    const params = new URLSearchParams();
    if (filters.length) params.set('filters', JSON.stringify(filters));
    if (this.query) params.set('q', this.query);
    const query = params.toString();
    return this.deskUrl + '/app/Task' + (query ? '?' + query : '');
  }
  async openTask(name: string): Promise<void> {
    const epoch = ++this.detailEpoch;
    this.error.set('');
    try {
      const detail = await this.api.getDocument<TaskDetail>('Task', name);
      if (epoch !== this.detailEpoch) return;
      this.detail.set(detail);
      this.editStatus = detail.status || 'Open';
      this.editPriority = detail.priority || 'Medium';
      this.editDescription = detail.description || '';
      this.taskDialog.nativeElement.showModal();
      void this.router.navigate([], {
        queryParams: { task: name },
        replaceUrl: true,
      });
    } catch (error) {
      this.fail(error);
    }
  }
  closeTask(): void {
    ++this.detailEpoch;
    this.taskDialog?.nativeElement.close();
    this.detail.set(null);
    void this.router.navigate([], { queryParams: {}, replaceUrl: true });
  }
  async saveTask(): Promise<void> {
    const detail = this.detail();
    if (!detail || !this.canWrite() || this.saving()) return;
    this.saving.set(true);
    this.error.set('');
    const start = performance.now();
    try {
      const saved = await this.api.saveDocument<TaskDetail>(
        'Task',
        detail.name,
        {
          status: this.editStatus,
          priority: this.editPriority,
          description: this.editDescription,
        },
      );
      this.detail.set(saved);
      this.writeMs.set(Math.round(performance.now() - start));
      this.notice.set('Task saved through Baobab’s document lifecycle.');
      await this.refresh();
    } catch (error) {
      this.fail(error);
    } finally {
      this.saving.set(false);
    }
  }
  newTask(): void {
    this.draft = {
      subject: '',
      description: '',
      project: '',
      priority: 'Medium',
      due_date: '',
    };
    this.createDialog.nativeElement.showModal();
  }
  cancelCreate(): void {
    this.createDialog?.nativeElement.close();
  }
  async createTask(): Promise<void> {
    if (!this.draft.subject.trim() || !this.canCreate() || this.saving())
      return;
    this.saving.set(true);
    this.error.set('');
    try {
      const saved = await this.api.request<TaskDetail>('/api/document/Task', {
        method: 'POST',
        body: JSON.stringify({
          ...this.draft,
          subject: this.draft.subject.trim(),
          status: 'Open',
          project: this.draft.project || null,
          due_date: this.draft.due_date || null,
        }),
      });
      this.cancelCreate();
      this.notice.set('Task created. It is available in the portal and Desk.');
      this.resetFilters();
      await this.openTask(saved.name);
    } catch (error) {
      this.fail(error);
    } finally {
      this.saving.set(false);
    }
  }
  due(value: string | null | undefined): string {
    if (!value) return 'No due date';
    const date = new Date(value.slice(0, 10) + 'T00:00:00');
    if (!Number.isFinite(date.getTime())) return 'No due date';
    return new Intl.DateTimeFormat(undefined, {
      day: 'numeric',
      month: 'short',
      year: 'numeric',
    }).format(date);
  }
  late(task: TaskRow): boolean {
    const d = new Date();
    const today = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    return (
      task.status !== 'Done' &&
      !!task.dueDate &&
      task.dueDate.slice(0, 10) < today
    );
  }
  relative(value: string | null | undefined): string {
    if (!value) return 'Not yet recorded';
    const seconds = Math.max(
      0,
      Math.floor((Date.now() - Date.parse(value)) / 1000),
    );
    if (!Number.isFinite(seconds)) return 'Not yet recorded';
    if (seconds < 10) return 'Just now';
    if (seconds < 60) return `${seconds}s ago`;
    if (seconds < 3600) return `${Math.floor(seconds / 60)}m ago`;
    if (seconds < 86400) return `${Math.floor(seconds / 3600)}h ago`;
    return `${Math.floor(seconds / 86400)}d ago`;
  }
  timestamp(value: string | null | undefined): string {
    return !value || !Number.isFinite(Date.parse(value))
      ? ''
      : new Intl.DateTimeFormat(undefined, {
          dateStyle: 'medium',
          timeStyle: 'long',
        }).format(new Date(value));
  }
  private fail(error: unknown): void {
    if (error instanceof BaobabApiError && error.status === 401) {
      const hadSession = !!this.user();
      this.closeTask();
      this.cancelCreate();
      this.user.set(null);
      this.api.clearSession();
      this.clearWorkspace();
      this.error.set(
        hadSession
          ? 'Your session ended. Please sign in again.'
          : 'Sign-in failed. Check your details and workspace.',
      );
      return;
    }
    if (error instanceof BaobabApiError) {
      const details = error.details as { detail?: string };
      this.error.set(
        details?.detail ||
          (error.status === 403
            ? 'Your account does not have permission for this action.'
            : error.message),
      );
    } else
      this.error.set(
        error instanceof Error
          ? error.message
          : 'Something went wrong. Please try again.',
      );
  }
  ngOnDestroy(): void {
    clearTimeout(this.searchTimer);
  }
  private clearWorkspace(): void {
    ++this.epoch;
    ++this.detailEpoch;
    clearTimeout(this.searchTimer);
    this.user.set(null);
    this.summary.set(null);
    this.page.set({ items: [], total: 0, limit: TASKS_SHOWN, offset: 0 });
    this.projects.set([]);
    this.detail.set(null);
    this.canWrite.set(false);
    this.canCreate.set(false);
    this.readMs.set(0);
    this.writeMs.set(0);
    this.notice.set('');
    this.query = '';
    this.status = '';
    this.priority = '';
    this.project = '';
    this.offset = 0;
    this.view.set('overview');
    this.loading.set(false);
  }
}
