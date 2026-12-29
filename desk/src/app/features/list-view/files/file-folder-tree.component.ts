import { ChangeDetectionStrategy, Component, effect, inject, input, output, signal, untracked } from '@angular/core';
import { BbIcon } from '@baobab/ui-angular';

import { FileFolderService } from './file-folder.service';
import { folderName, joinFolder } from './file-format';

interface TreeRow {
  path: string;
  depth: number;
}

/**
 * The folder tree beside the files. Each level is read when it is opened, so a store with thousands of folders costs
 * only what is open.
 */
@Component({
  selector: 'app-file-folder-tree',
  imports: [BbIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @for (row of rows(); track row.path) {
      <button type="button" (click)="open(row.path)"
        class="flex w-full items-center gap-1.5 rounded-md py-1.5 pr-2 text-left text-xs transition-colors hover:bg-accent"
        [style.paddingLeft]="(row.depth * 0.75 + 0.5) + 'rem'"
        [class.bg-accent]="active() === row.path" [class.font-medium]="active() === row.path"
        [class.text-foreground]="active() === row.path" [class.text-muted-foreground]="active() !== row.path">
        <span (click)="toggle(row.path, $event)" class="flex w-3 shrink-0 justify-center">
          @if (children()[row.path]?.length !== 0) {
            <bb-icon [name]="expanded().has(row.path) ? 'chevron-down' : 'chevron-right'" [size]="12" class="opacity-60" />
          }
        </span>
        <bb-icon [name]="expanded().has(row.path) ? 'folder-open' : 'folder'" [size]="14"
          [class.text-brand]="active() === row.path" [class.text-warning]="active() !== row.path" />
        <span class="truncate">{{ label(row.path) }}</span>
      </button>
    }
  `
})
export class FileFolderTreeComponent {
  private readonly folders = inject(FileFolderService);

  /** The folder shown beside the tree. */
  readonly active = input('');
  /** Bumped by the browser after a folder is made, so the tree reads the open levels again. */
  readonly version = input(0);
  readonly opened = output<string>();

  protected readonly children = signal<Record<string, string[]>>({});
  protected readonly expanded = signal(new Set<string>(['']));
  protected readonly rows = signal<TreeRow[]>([{ path: '', depth: 0 }]);

  constructor() {
    effect(() => {
      this.version();
      untracked(() => {
        this.children.set({});
        for (const path of this.expanded()) this.load(path);
      });
    });
    effect(() => {
      // Opening a folder from the list or a breadcrumb opens its parents here.
      const active = this.active();
      untracked(() => this.openParents(active));
    });
  }

  private openParents(active: string): void {
    const parts = active ? active.split('/') : [];
    const next = new Set(this.expanded());
    let path = '';
    let added = false;
    for (const part of parts) {
      if (!next.has(path)) { next.add(path); added = true; }
      path = joinFolder(path, part);
    }
    if (!added) return;
    this.expanded.set(next);
    for (const open of next) if (!(open in this.children())) this.load(open);
    this.rebuild();
  }

  protected label(path: string): string {
    return folderName(path);
  }

  protected open(path: string): void {
    this.opened.emit(path);
    if (!this.expanded().has(path)) this.toggle(path);
  }

  protected toggle(path: string, event?: Event): void {
    event?.stopPropagation();
    const next = new Set(this.expanded());
    if (next.has(path)) next.delete(path);
    else {
      next.add(path);
      if (!(path in this.children())) this.load(path);
    }
    this.expanded.set(next);
    this.rebuild();
  }

  private load(path: string): void {
    this.folders.folder(path, { size: 1 }).subscribe({
      next: folder => {
        this.children.update(current => ({ ...current, [path]: folder.folders }));
        this.rebuild();
      },
      error: () => undefined
    });
  }

  private rebuild(): void {
    const rows: TreeRow[] = [];
    const walk = (path: string, depth: number) => {
      rows.push({ path, depth });
      if (!this.expanded().has(path)) return;
      for (const child of this.children()[path] ?? []) walk(joinFolder(path, child), depth + 1);
    };
    walk('', 0);
    this.rows.set(rows);
  }
}
