import { ChangeDetectionStrategy, Component, computed, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { IconComponent } from '../../shared/ui/icon/icon.component';

interface FolderNode {
  path: string;
  label: string;
  depth: number;
}

@Component({
  selector: 'app-file-browser',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './file-browser.component.html'
})
export class FileBrowserComponent {
  readonly rows = input<BaobabDocument[]>([]);
  readonly doctype = input.required<string>();

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly activeFolder = signal('/');
  protected readonly folderNodes = computed(() => this.buildFolderNodes());
  protected readonly breadcrumbs = computed(() => this.buildBreadcrumbs());
  protected readonly visibleFolders = computed(() => {
    const current = this.activeFolder();
    return this.folderNodes().filter(node => this.parentPath(node.path) === current);
  });
  protected readonly visibleFiles = computed(() => {
    const current = this.activeFolder();
    return this.rows().filter(row => this.resolveFolderPath(row) === current);
  });

  protected selectFolder(path: string): void {
    this.activeFolder.set(path);
  }

  protected fileLabel(row: BaobabDocument): string {
    return String(row['original_file_name'] ?? row['file_name'] ?? row['name'] ?? 'File');
  }

  protected fileMeta(row: BaobabDocument): string {
    return [row['content_type'], row['file_size'] ? `${row['file_size']} bytes` : null]
      .filter(Boolean)
      .map(value => String(value))
      .join(' | ');
  }

  protected fileHref(row: BaobabDocument): string {
    const fileUrl = row['file_url'];
    if (typeof fileUrl === 'string' && fileUrl.trim()) {
      return fileUrl;
    }

    return `/api/core/files/${encodeURIComponent(String(row['name'] ?? ''))}/content`;
  }

  protected folderIndent(depth: number): string {
    return `${depth * 0.875}rem`;
  }

  private buildFolderNodes(): FolderNode[] {
    const folders = new Set<string>(['/']);
    for (const row of this.rows()) {
      const folder = this.resolveFolderPath(row);
      folders.add(folder);
      for (const ancestor of this.ancestors(folder)) {
        folders.add(ancestor);
      }
    }

    return [...folders]
      .sort((left, right) => left.localeCompare(right))
      .map(path => ({
        path,
        label: path === '/' ? 'Root' : path.split('/').filter(Boolean).at(-1) ?? 'Folder',
        depth: path === '/' ? 0 : path.split('/').filter(Boolean).length - 1
      }));
  }

  private buildBreadcrumbs(): Array<{ label: string; path: string }> {
    const folder = this.activeFolder();
    const parts = folder.split('/').filter(Boolean);
    const breadcrumbs = [{ label: 'Root', path: '/' }];
    let current = '';
    for (const part of parts) {
      current += `/${part}`;
      breadcrumbs.push({ label: part, path: current });
    }
    return breadcrumbs;
  }

  private resolveFolderPath(row: BaobabDocument): string {
    const folderPath = String(row['folder_path'] ?? '').trim();
    if (folderPath) {
      return this.normalizePath(folderPath);
    }

    const storagePath = String(row['storage_path'] ?? '').trim();
    if (!storagePath) {
      return '/';
    }

    const segments = storagePath.split('/').filter(Boolean);
    if (segments.length <= 1) {
      return '/';
    }

    return this.normalizePath(`/${segments.slice(0, -1).join('/')}`);
  }

  private ancestors(path: string): string[] {
    const segments = path.split('/').filter(Boolean);
    const ancestors: string[] = [];
    for (let index = 0; index < segments.length - 1; index += 1) {
      ancestors.push(`/${segments.slice(0, index + 1).join('/')}`);
    }
    return ancestors;
  }

  private normalizePath(path: string): string {
    const normalized = `/${path.replace(/\\/g, '/').split('/').filter(Boolean).join('/')}`;
    return normalized === '/' ? normalized : normalized.replace(/\/+$/, '');
  }

  private parentPath(path: string): string | null {
    if (path === '/') {
      return null;
    }

    const segments = path.split('/').filter(Boolean);
    if (segments.length <= 1) {
      return '/';
    }

    return `/${segments.slice(0, -1).join('/')}`;
  }
}
