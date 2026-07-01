import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { finalize } from 'rxjs';

import { BaobabHttpService } from '../../data-access/api/baobab-http.service';
import { BaobabDocument } from '../../data-access/models/baobab-api.models';
import { APP_ROUTE, DESK_ROUTE } from '../../utils/constants/routes.const';
import { IconComponent } from '../../shared/ui/icon/icon.component';
import { OverlayManagerService } from '../../shared/ui/dialog/overlay-manager.service';

interface FolderNode {
  path: string;
  label: string;
  depth: number;
}

const FOLDER_MARKER_FILENAME = '.baobab-folder';
const FOLDER_MARKER_CONTENT_TYPE = 'application/x-baobab-folder';
type FileViewMode = 'list' | 'grid';

@Component({
  selector: 'app-file-browser',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './file-browser.component.html'
})
export class FileBrowserComponent {
  private readonly http = inject(BaobabHttpService);
  private readonly overlay = inject(OverlayManagerService);

  readonly rows = input<BaobabDocument[]>([]);
  readonly doctype = input.required<string>();
  readonly changed = output<void>();

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly activeFolder = signal('/');
  protected readonly uploadPrivate = signal(true);
  protected readonly creatingFolder = signal(false);
  protected readonly newFolderName = signal('');
  protected readonly uploading = signal(false);
  protected readonly uploadDialogOpen = signal(false);
  protected readonly pendingFile = signal<File | null>(null);
  protected readonly search = signal('');
  protected readonly viewMode = signal<FileViewMode>('list');
  protected readonly dragActive = signal(false);
  protected readonly folderNodes = computed(() => this.buildFolderNodes());
  protected readonly breadcrumbs = computed(() => this.buildBreadcrumbs());
  protected readonly visibleFolders = computed(() => {
    const current = this.activeFolder();
    return this.folderNodes().filter(node => this.parentPath(node.path) === current);
  });
  protected readonly visibleFiles = computed(() => {
    const current = this.activeFolder();
    const query = this.search().trim().toLowerCase();
    return this.rows().filter(row =>
      this.resolveFolderPath(row) === current
      && !this.isFolderMarker(row)
      && (!query || this.fileLabel(row).toLowerCase().includes(query))
    );
  });

  protected selectFolder(path: string): void {
    this.activeFolder.set(path);
  }

  protected toggleCreateFolder(): void {
    this.creatingFolder.update(current => !current);
    if (!this.creatingFolder()) {
      this.newFolderName.set('');
    }
  }

  protected createFolder(): void {
    const folderName = this.newFolderName().trim();
    if (!folderName) {
      this.overlay.showError('Folder Required', 'Enter a folder name first.');
      return;
    }

    const folderPath = this.joinPath(this.activeFolder(), folderName);
    const marker = new File(['folder'], FOLDER_MARKER_FILENAME, { type: FOLDER_MARKER_CONTENT_TYPE });
    this.uploading.set(true);
    this.http.uploadFile(marker, {
      documentType: this.doctype(),
      folderPath,
      isPrivate: true
    }).pipe(finalize(() => this.uploading.set(false))).subscribe({
      next: () => {
        this.newFolderName.set('');
        this.creatingFolder.set(false);
        this.activeFolder.set(folderPath);
        this.changed.emit();
        this.overlay.showSuccess('Folder Created', `${folderName} was created in file storage.`);
      },
      error: () => undefined
    });
  }

  protected uploadSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file) {
      return;
    }

    this.queueUpload(file);
  }

  protected queueUpload(file: File): void {
    this.pendingFile.set(file);
    this.uploadPrivate.set(true);
    this.uploadDialogOpen.set(true);
  }

  protected cancelUpload(): void {
    this.pendingFile.set(null);
    this.uploadDialogOpen.set(false);
  }

  protected confirmUpload(): void {
    const file = this.pendingFile();
    if (!file) {
      return;
    }

    this.uploading.set(true);
    this.http.uploadFile(file, {
      documentType: this.doctype(),
      folderPath: this.activeFolder(),
      isPrivate: this.uploadPrivate()
    }).pipe(finalize(() => this.uploading.set(false))).subscribe({
      next: () => {
        this.cancelUpload();
        this.changed.emit();
        this.overlay.showSuccess('File Uploaded', `${file.name} was uploaded.`);
      },
      error: () => undefined
    });
  }

  protected onDrop(event: DragEvent): void {
    event.preventDefault();
    this.dragActive.set(false);
    const file = event.dataTransfer?.files?.[0];
    if (file) {
      this.queueUpload(file);
    }
  }

  protected onDragOver(event: DragEvent): void {
    event.preventDefault();
    this.dragActive.set(true);
  }

  protected onDragLeave(event: DragEvent): void {
    event.preventDefault();
    this.dragActive.set(false);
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

  protected fileIcon(row: BaobabDocument): string {
    const contentType = String(row['content_type'] ?? '').toLowerCase();
    const name = this.fileLabel(row).toLowerCase();
    if (contentType.startsWith('image/')) {
      return 'file-image';
    }
    if (contentType.startsWith('video/')) {
      return 'file-video';
    }
    if (/\.(zip|rar|7z|tar|gz)$/i.test(name)) {
      return 'file-archive';
    }
    return 'file-text';
  }

  protected isPrivateFile(row: BaobabDocument): boolean {
    return row['is_private'] === true || String(row['is_private']).toLowerCase() === 'true';
  }

  protected formatFileSize(row: BaobabDocument): string {
    const value = Number(row['file_size'] ?? 0);
    if (!Number.isFinite(value) || value <= 0) {
      return 'Unknown';
    }
    if (value < 1024) {
      return `${value} B`;
    }
    if (value < 1024 * 1024) {
      return `${(value / 1024).toFixed(1)} KB`;
    }
    return `${(value / 1024 / 1024).toFixed(1)} MB`;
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
      const folder = this.resolveFolderNodePath(row);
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

  private resolveFolderNodePath(row: BaobabDocument): string {
    if (this.isFolderMarker(row)) {
      const folderPath = String(row['folder_path'] ?? '').trim();
      if (folderPath) {
        return this.normalizePath(folderPath);
      }

      const storagePath = String(row['storage_path'] ?? '').trim().replace(/\\/g, '/');
      const markerIndex = storagePath.lastIndexOf(`/${FOLDER_MARKER_FILENAME}`);
      if (markerIndex >= 0) {
        return this.normalizePath(storagePath.slice(0, markerIndex));
      }
    }

    return this.resolveFolderPath(row);
  }

  private isFolderMarker(row: BaobabDocument): boolean {
    return this.fileLabel(row) === FOLDER_MARKER_FILENAME
      || String(row['content_type'] ?? '') === FOLDER_MARKER_CONTENT_TYPE;
  }

  private joinPath(parent: string, child: string): string {
    const safeChild = child.replace(/[\\/]+/g, '-').trim();
    return this.normalizePath(parent === '/' ? `/${safeChild}` : `${parent}/${safeChild}`);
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
