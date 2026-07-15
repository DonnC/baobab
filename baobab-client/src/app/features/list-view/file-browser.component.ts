import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { catchError, of } from 'rxjs';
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

interface FolderTreeNode {
  path: string;
  label: string;
  depth: number;
  children: FolderTreeNode[];
}

interface VisibleFolderTreeNode {
  path: string;
  label: string;
  depth: number;
  hasChildren: boolean;
  expanded: boolean;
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
  private readonly folderMarkerRows = signal<BaobabDocument[]>([]);
  private readonly folderSourceRows = computed(() => {
    const merged = new Map<string, BaobabDocument>();
    for (const row of this.rows()) {
      merged.set(String(row['name'] ?? crypto.randomUUID()), row);
    }
    for (const row of this.folderMarkerRows()) {
      merged.set(String(row['name'] ?? crypto.randomUUID()), row);
    }
    return [...merged.values()];
  });
  protected readonly folderNodes = computed(() => this.buildFolderNodes());
  protected readonly folderTree = computed(() => this.buildFolderTree());
  protected readonly visibleFolderTree = computed(() => this.flattenFolderTree(this.folderTree()));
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

  constructor() {
    effect((onCleanup) => {
      const doctype = this.doctype();
      this.rows();

      if (doctype !== 'File') {
        this.folderMarkerRows.set([]);
        return;
      }

      const subscription = this.http.getList('File', {
        file_name: FOLDER_MARKER_FILENAME,
        limit: 500,
        offset: 0
      }).pipe(
        catchError(() => of<BaobabDocument[]>([]))
      ).subscribe(rows => {
        this.folderMarkerRows.set(rows);
      });

      onCleanup(() => subscription.unsubscribe());
    });

    effect(() => {
      const activeFolder = this.activeFolder();
      const tree = this.folderTree();
      const expanded = new Set(this.expandedFolders());
      for (const ancestor of this.expandableAncestors(activeFolder, tree)) {
        expanded.add(ancestor);
      }
      if (!this.sameSet(expanded, this.expandedFolders())) {
        this.expandedFolders.set(expanded);
      }
    });
  }

  private readonly expandedFolders = signal<Set<string>>(new Set(['/']));

  protected selectFolder(path: string): void {
    this.activeFolder.set(path);
  }

  protected toggleFolder(path: string): void {
    this.expandedFolders.update(current => {
      const next = new Set(current);
      if (next.has(path)) {
        next.delete(path);
      } else {
        next.add(path);
      }
      return next;
    });
  }

  protected openFolderFromTree(path: string, hasChildren: boolean): void {
    this.selectFolder(path);
    if (hasChildren) {
      this.toggleFolder(path);
    }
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

  protected fileModified(row: BaobabDocument): string {
    const value = row['modified_at'] ?? row['created_at'] ?? row['creation'];
    if (typeof value !== 'string' || !value.trim()) {
      return '--';
    }

    const parsed = Date.parse(value);
    if (Number.isNaN(parsed)) {
      return value;
    }

    return new Intl.DateTimeFormat('en-GB', {
      day: '2-digit',
      month: '2-digit',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit'
    }).format(new Date(parsed)).replace(',', '');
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
    for (const row of this.folderSourceRows()) {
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

  private buildFolderTree(): FolderTreeNode[] {
    const sortedPaths = this.folderNodes()
      .map(node => node.path)
      .sort((left, right) => left.localeCompare(right));
    const rootNodes: FolderTreeNode[] = [];
    const nodeMap = new Map<string, FolderTreeNode>();

    for (const path of sortedPaths) {
      const node: FolderTreeNode = {
        path,
        label: path === '/' ? 'Root' : path.split('/').filter(Boolean).at(-1) ?? 'Folder',
        depth: path === '/' ? 0 : path.split('/').filter(Boolean).length - 1,
        children: []
      };
      nodeMap.set(path, node);

      const parent = this.parentPath(path);
      if (!parent) {
        rootNodes.push(node);
        continue;
      }

      const parentNode = nodeMap.get(parent);
      if (parentNode) {
        parentNode.children.push(node);
      } else {
        rootNodes.push(node);
      }
    }

    return rootNodes;
  }

  private flattenFolderTree(nodes: FolderTreeNode[]): VisibleFolderTreeNode[] {
    const expanded = this.expandedFolders();
    const visible: VisibleFolderTreeNode[] = [];

    const visit = (node: FolderTreeNode): void => {
      const hasChildren = node.children.length > 0;
      const isExpanded = expanded.has(node.path);
      visible.push({
        path: node.path,
        label: node.label,
        depth: node.depth,
        hasChildren,
        expanded: isExpanded
      });

      if (hasChildren && isExpanded) {
        for (const child of node.children) {
          visit(child);
        }
      }
    };

    for (const node of nodes) {
      visit(node);
    }

    return visible;
  }

  private expandableAncestors(path: string, nodes: FolderTreeNode[]): string[] {
    const ancestors: string[] = [];
    let current = this.parentPath(path);
    while (current) {
      if (this.nodeHasChildren(current, nodes)) {
        ancestors.push(current);
      }
      current = this.parentPath(current);
    }
    return ancestors;
  }

  private nodeHasChildren(path: string, nodes: FolderTreeNode[]): boolean {
    for (const node of nodes) {
      if (node.path === path) {
        return node.children.length > 0;
      }
      if (node.children.length > 0 && this.nodeHasChildren(path, node.children)) {
        return true;
      }
    }
    return false;
  }

  private sameSet(left: Set<string>, right: Set<string>): boolean {
    if (left.size !== right.size) {
      return false;
    }

    for (const value of left) {
      if (!right.has(value)) {
        return false;
      }
    }

    return true;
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
