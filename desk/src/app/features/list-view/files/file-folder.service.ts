import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

import { API_BASE_URL } from '../../../utils/constants/api-endpoints.const';

/** One file as the folder read gives it. The server keeps where and how it is stored. */
export interface FolderFile {
  id: string;
  name: string;
  fileName: string;
  contentType: string | null;
  size: number;
  privateFile: boolean;
  owner: string | null;
  modifiedAt: string | null;
  url: string | null;
  attachedToType: string | null;
  attachedToId: string | null;
}

/** A folder: the folders directly in it and one page of its files. */
export interface FileFolder {
  path: string;
  folders: string[];
  moreFolders: boolean;
  files: FolderFile[];
  total: number;
  page: number;
  size: number;
}

export interface FolderBrowse {
  search?: string;
  sort?: 'modified' | 'name';
  page?: number;
  size?: number;
}

/** Reads one folder at a time from the server, counted there and limited to files the user may read. */
@Injectable({ providedIn: 'root' })
export class FileFolderService {
  private readonly http = inject(HttpClient);

  folder(path: string, browse: FolderBrowse = {}): Observable<FileFolder> {
    let params = new HttpParams().set('path', path).set('page', String(browse.page ?? 1)).set('size', String(browse.size ?? 50));
    if (browse.search?.trim()) params = params.set('search', browse.search.trim());
    if (browse.sort === 'name') params = params.set('sort', 'name');
    return this.http.get<FileFolder>(`${API_BASE_URL}/api/core/files/folder`, { params });
  }
}
