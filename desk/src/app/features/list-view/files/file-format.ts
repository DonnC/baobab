import { FolderFile } from './file-folder.service';

/** Who stored a file, as people read it; the framework's own account shows as System. */
export function fileOwner(file: FolderFile): string {
  const owner = file.owner?.trim();
  if (!owner || owner === 'baobab' || owner === 'system') return 'System';
  return owner;
}

export function fileSize(file: FolderFile): string {
  const value = Number(file.size ?? 0);
  if (!Number.isFinite(value) || value <= 0) return '';
  if (value < 1024) return `${value} B`;
  if (value < 1024 * 1024) return `${(value / 1024).toFixed(1)} KB`;
  return `${(value / 1024 / 1024).toFixed(1)} MB`;
}

export function fileIcon(file: FolderFile): string {
  const type = (file.contentType ?? '').toLowerCase();
  const name = file.fileName.toLowerCase();
  if (type.startsWith('image/')) return 'file-image';
  if (type.startsWith('video/')) return 'file-video';
  if (/\.(zip|rar|7z|tar|gz)$/.test(name)) return 'file-archive';
  return 'file-text';
}

/** The address that opens a file: its own link, or the content read by id. */
export function fileHref(file: FolderFile): string {
  return file.url?.trim() ? file.url : `/api/core/files/${encodeURIComponent(file.id)}/content`;
}

/** Paths have no leading or trailing slash; "" is the top. */
export function joinFolder(parent: string, child: string): string {
  const clean = child.trim().replace(/^\/+|\/+$/g, '');
  return parent ? `${parent}/${clean}` : clean;
}

export function parentFolder(path: string): string {
  const at = path.lastIndexOf('/');
  return at < 0 ? '' : path.slice(0, at);
}

export function folderName(path: string): string {
  return path ? path.slice(path.lastIndexOf('/') + 1) : 'Files';
}
