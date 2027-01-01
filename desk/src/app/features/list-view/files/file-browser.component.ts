import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { BbDatetime, BbIcon, BbOverlay } from '@baobab/ui-angular';

import { BaobabHttpService } from '../../../data-access/api/baobab-http.service';
import { APP_ROUTE, DESK_ROUTE } from '../../../utils/constants/routes.const';
import { RecordShareComponent } from '../../sharing/record-share.component';
import { FileFolder, FileFolderService, FolderFile } from './file-folder.service';
import { fileHref, fileIcon, fileOwner, fileSize, folderName, joinFolder } from './file-format';
import { FileFolderTreeComponent } from './file-folder-tree.component';
import { FileUploadDialogComponent } from './file-upload-dialog.component';

/** The file Desk keeps in an empty folder so it shows; the server never lists it as a file. */
const FOLDER_MARKER = '.baobab-folder';
const PAGE_SIZE = 50;

/**
 * Files by folder: a tree that opens level by level, the folder's own folders, and its files a page at a time, read
 * from the server, so it behaves the same with ten files or a million.
 */
@Component({
  selector: 'app-file-browser',
  host: { class: 'flex min-h-0 flex-1' },
  imports: [RouterLink, BbIcon, BbDatetime, RecordShareComponent, FileFolderTreeComponent, FileUploadDialogComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './file-browser.component.html'
})
export class FileBrowserComponent {
  private readonly http = inject(BaobabHttpService);
  private readonly folders = inject(FileFolderService);
  private readonly overlay = inject(BbOverlay);

  readonly documentType = input.required<string>();
  readonly changed = output<void>();

  protected readonly deskRoute = DESK_ROUTE;
  protected readonly appRoute = APP_ROUTE;
  protected readonly path = signal('');
  protected readonly search = signal('');
  protected readonly sort = signal<'modified' | 'name'>('modified');
  protected readonly page = signal(1);
  protected readonly viewMode = signal<'list' | 'grid'>('list');
  protected readonly folder = signal<FileFolder | null>(null);
  protected readonly loading = signal(false);
  protected readonly treeVersion = signal(0);
  protected readonly creatingFolder = signal(false);
  protected readonly newFolderName = signal('');
  protected readonly pendingFile = signal<File | null>(null);
  protected readonly uploading = signal(false);
  protected readonly dragActive = signal(false);

  protected readonly crumbs = computed(() => {
    const parts = this.path() ? this.path().split('/') : [];
    const crumbs = [{ label: 'Files', path: '' }];
    let path = '';
    for (const part of parts) {
      path = joinFolder(path, part);
      crumbs.push({ label: part, path });
    }
    return crumbs;
  });
  protected readonly title = computed(() => folderName(this.path()));
  protected readonly range = computed(() => {
    const folder = this.folder();
    if (!folder || folder.total === 0) return '';
    const first = (folder.page - 1) * folder.size + 1;
    return `${first}–${first + folder.files.length - 1} of ${folder.total}`;
  });
  protected readonly hasNext = computed(() => {
    const folder = this.folder();
    return !!folder && folder.page * folder.size < folder.total;
  });

  protected readonly owner = fileOwner;
  protected readonly size = fileSize;
  protected readonly icon = fileIcon;
  protected readonly href = fileHref;

  private searchTimer?: ReturnType<typeof setTimeout>;
  /** Only the latest read is shown, so a slow answer for a folder left behind never replaces the open one. */
  private latest = 0;

  constructor() {
    effect(() => {
      const request = { path: this.path(), search: this.search(), sort: this.sort(), page: this.page() };
      untracked(() => this.load(request));
    });
  }

  protected openFolder(path: string): void {
    this.path.set(path);
    this.page.set(1);
    this.creatingFolder.set(false);
  }

  protected openChild(name: string): void {
    this.openFolder(joinFolder(this.path(), name));
  }

  protected typed(text: string): void {
    clearTimeout(this.searchTimer);
    this.searchTimer = setTimeout(() => {
      this.search.set(text);
      this.page.set(1);
    }, 250);
  }

  protected toggleSort(): void {
    this.sort.update(sort => (sort === 'modified' ? 'name' : 'modified'));
    this.page.set(1);
  }

  protected turn(step: number): void {
    this.page.update(page => Math.max(1, page + step));
  }

  protected createFolder(): void {
    const name = this.newFolderName().trim();
    if (!name) {
      this.overlay.showError('Folder name needed', 'Enter a name for the folder.');
      return;
    }
    const path = joinFolder(this.path(), name);
    const marker = new File(['folder'], FOLDER_MARKER, { type: 'application/x-baobab-folder' });
    this.uploading.set(true);
    this.http.uploadFile(marker, { documentType: this.documentType(), folderPath: path, isPrivate: true })
      .pipe(finalize(() => this.uploading.set(false)))
      .subscribe({
        next: () => {
          this.newFolderName.set('');
          this.creatingFolder.set(false);
          this.treeVersion.update(version => version + 1);
          this.openFolder(path);
        },
        error: () => undefined
      });
  }

  protected picked(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (file) this.pendingFile.set(file);
  }

  protected dropped(event: DragEvent): void {
    event.preventDefault();
    this.dragActive.set(false);
    const file = event.dataTransfer?.files?.[0];
    if (file) this.pendingFile.set(file);
  }

  protected dragOver(event: DragEvent, active: boolean): void {
    event.preventDefault();
    this.dragActive.set(active);
  }

  protected upload(privateFile: boolean): void {
    const file = this.pendingFile();
    if (!file) return;
    this.uploading.set(true);
    this.http.uploadFile(file, { documentType: this.documentType(), folderPath: this.path(), isPrivate: privateFile })
      .pipe(finalize(() => this.uploading.set(false)))
      .subscribe({
        next: () => {
          this.pendingFile.set(null);
          this.overlay.showSuccess('File uploaded', `${file.name} is in ${this.title()}.`);
          this.reload();
          this.changed.emit();
        },
        error: () => undefined
      });
  }

  protected reload(): void {
    this.load({ path: this.path(), search: this.search(), sort: this.sort(), page: this.page() });
  }

  protected trackFile(_: number, file: FolderFile): string {
    return file.id;
  }

  private load(request: { path: string; search: string; sort: 'modified' | 'name'; page: number }): void {
    const ticket = ++this.latest;
    this.loading.set(true);
    this.folders.folder(request.path, { search: request.search, sort: request.sort, page: request.page, size: PAGE_SIZE })
      .pipe(finalize(() => { if (ticket === this.latest) this.loading.set(false); }))
      .subscribe({
        next: folder => { if (ticket === this.latest) this.folder.set(folder); },
        error: () => { if (ticket === this.latest) this.folder.set(null); }
      });
  }
}
