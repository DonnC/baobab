import { Injectable, inject, signal } from '@angular/core';

import { Session } from './session';

export const STATUSES = ['Open', 'In Progress', 'Blocked', 'Done'];
export const PRIORITIES = ['Low', 'Medium', 'High'];

/** A quick look: a few records here, everything else in Desk. */
const TASKS_SHOWN = 8;
const PROJECTS_SHOWN = 6;

export interface Overview {
  total: number;
  /** Null when the person may not see the field it counts. */
  active: number | null;
  done: number | null;
  blocked: number | null;
  overdue: number | null;
  projects: number;
}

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

export interface TaskPage {
  items: TaskRow[];
  total: number;
}

export interface TaskFilter {
  query: string;
  status: string;
  project: string;
}

export interface Task {
  name: string;
  subject: string;
  status: string;
  priority: string;
  description?: string;
  due_date?: string;
  created_at?: string;
  modified_at?: string;
  modified_by?: string;
  version: number;
  sub_task_items?: { title: string; status?: string }[];
}

export interface Project {
  id: string;
  name: string;
  project_name: string;
  description?: string;
  status: string;
  start_date?: string;
  end_date?: string;
}

/** Tasks and projects on the server. Writes go through the document API, so Desk's rules and history apply. */
@Injectable({ providedIn: 'root' })
export class Tasks {
  private readonly session = inject(Session);
  private readonly changed = signal(0);

  /** Changes after every write. A resource that reads it in its `params` loads again. */
  readonly version = this.changed.asReadonly();

  // Each read takes the resource's abort signal: a filter changed or a page left cancels the request in flight.
  overview(signal?: AbortSignal): Promise<Overview> {
    return this.session.request('/api/task/portal/overview', { signal });
  }

  list(filter: Partial<TaskFilter> = {}, signal?: AbortSignal): Promise<TaskPage> {
    const params = new URLSearchParams({ limit: String(TASKS_SHOWN) });
    for (const [name, value] of Object.entries(filter)) if (value) params.set(name, value);
    return this.session.request('/api/task/portal/tasks?' + params, { signal });
  }

  /** The newest projects as cards, with their description (a text field, so the whole record is read). */
  projects(signal?: AbortSignal): Promise<Project[]> {
    return this.session.request(`/api/document/Project?limit=${PROJECTS_SHOWN}&count=false`, { signal });
  }

  /** Projects to pick from: only the id and the names a choice shows. */
  projectChoices(signal?: AbortSignal): Promise<Project[]> {
    return this.session.request(`/api/document/Project?limit=${PROJECTS_SHOWN}&count=false&fields=id,name,project_name,status`, { signal });
  }

  get(name: string, signal?: AbortSignal): Promise<Task> {
    return this.session.request('/api/document/Task/' + encodeURIComponent(name), { signal });
  }

  create(values: Record<string, unknown>): Promise<Task> {
    return this.write('/api/document/Task', 'POST', values);
  }

  /** Sends the version it read, so the server refuses to overwrite what someone else saved meanwhile. */
  save(task: Task, values: Record<string, unknown>): Promise<Task> {
    return this.write('/api/document/Task/' + encodeURIComponent(task.name), 'PUT', { ...values, version: task.version });
  }

  private async write(path: string, method: string, values: Record<string, unknown>): Promise<Task> {
    const saved = await this.session.request<Task>(path, { method, body: JSON.stringify(values) });
    this.changed.update(count => count + 1);
    return saved;
  }
}
