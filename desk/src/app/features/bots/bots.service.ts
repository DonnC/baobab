import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject } from '@angular/core';
import { map, of } from 'rxjs';
import { silentHttpContext } from '../../core/interceptors/http-context-tokens';
import { resolveDocumentPermission } from '../../utils/helpers/workspace-catalog.helper';
import { ShellStateService } from '../shell/shell-state.service';

/** One run as the record's bot tab shows it. */
export interface BotRunRow { id: string; recordId: string; bot: string; state: string; reason: string | null; startedAt: string | null; }
/** A bot that works on a document type, to start from that type's records. */
export interface BotChoice { id: string; name: string; description: string | null; }

export const FINISHED_STATES = ['Done', 'Failed', 'Stopped', 'Not started'];

/** Badge colours by run state. */
export function runStateClass(state: string): string {
  return state === 'Done' ? 'bg-brand/10 text-brand' : ['Needs checking', 'Failed'].includes(state)
    ? 'bg-warning/10 text-warning' : state === 'Running' ? 'bg-sky-500/10 text-sky-700' : 'bg-muted text-muted-foreground';
}

/** Bot runs about one record, read as BotRun documents, and starts through /api/bots. */
@Injectable({ providedIn: 'root' })
export class BotsService {
  private readonly http = inject(HttpClient);
  private readonly shell = inject(ShellStateService);
  /** Whether the signed-in user may read bot runs; the tab shows only then. */
  readonly canRead = computed(() => resolveDocumentPermission(this.shell.status(), 'BotRun').read);

  /** The latest runs about one record: they record its type and name. */
  runsFor(documentType: string, name: string, limit = 20) {
    const filters = JSON.stringify([['reference_type', '=', documentType], ['reference_name', '=', name]]);
    return this.http.get<Record<string, unknown>[]>('/api/document/BotRun', {
      params: { limit, order_by: 'created_at', order: 'desc', filters }, context: silentHttpContext()
    }).pipe(map(rows => rows.map(row => ({
      id: String(row['name']), recordId: String(row['id'] ?? ''), bot: String(row['bot'] ?? ''), state: String(row['state'] ?? ''),
      reason: (row['reason'] as string) ?? null, startedAt: (row['started_at'] as string) ?? null
    } satisfies BotRunRow))));
  }

  /** Every bot, to name runs by their bot. A site has a bounded number of bots. */
  allBots() {
    return this.http.get<Record<string, unknown>[]>('/api/document/Bot', {
      params: { limit: 1000, order_by: 'bot_name', order: 'asc' }, context: silentHttpContext()
    }).pipe(map(rows => rows.map(row => ({
      choice: { id: String(row['id'] ?? ''), name: String(row['bot_name']), description: (row['description'] as string) ?? null } satisfies BotChoice,
      documents: String(row['documents'] ?? '').split(/,\s*/), on: row['state'] !== 'Off'
    }))));
  }

  /** Bots that work on this document type: they get a Run now button on its records. */
  botsFor(documentType: string) {
    return this.allBots().pipe(map(bots => bots.filter(bot => bot.on && bot.documents.includes(documentType)).map(bot => bot.choice)));
  }

  /** How many files each run kept, in one read of at most 200 file rows. */
  fileCounts(runIds: string[]) {
    if (!runIds.length) return of(new Map<string, number>());
    const filters = JSON.stringify([['attached_to_type', '=', 'BotRun'], ['attached_to_id', 'in', runIds]]);
    return this.http.get<Record<string, unknown>[]>('/api/document/File', {
      params: { limit: 200, filters }, context: silentHttpContext()
    }).pipe(map(rows => rows.reduce((counts, row) => {
      const run = String(row['attached_to_id'] ?? '');
      return counts.set(run, (counts.get(run) ?? 0) + 1);
    }, new Map<string, number>())));
  }

  /** Starts a bot about this record; the server checks the start permission and that the record can be read. */
  start(bot: string, documentType: string, name: string) {
    return this.http.post<{ id: string; state: string }>(`/api/bots/${encodeURIComponent(bot)}/runs`,
      { input: {}, reference_type: documentType, reference_name: name });
  }
}
