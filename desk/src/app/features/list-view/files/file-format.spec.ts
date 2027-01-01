import { describe, expect, it } from 'vitest';

import { fileOwner, fileSize, folderName, joinFolder, parentFolder } from './file-format';
import { FolderFile } from './file-folder.service';

const file = (over: Partial<FolderFile>): FolderFile => ({
  id: '1', name: '1', fileName: 'a.pdf', contentType: null, size: 0, privateFile: true, owner: null,
  modifiedAt: null, url: null, attachedToType: null, attachedToId: null, ...over
});

describe('file browser helpers', () => {
  it('joins and splits folder paths without slashes at the ends', () => {
    expect(joinFolder('', 'reports')).toBe('reports');
    expect(joinFolder('reports', '/2026/')).toBe('reports/2026');
    expect(parentFolder('reports/2026')).toBe('reports');
    expect(parentFolder('reports')).toBe('');
    expect(folderName('')).toBe('Files');
    expect(folderName('reports/2026')).toBe('2026');
  });

  it('names the framework as System and leaves size empty when unknown', () => {
    expect(fileOwner(file({ owner: 'baobab' }))).toBe('System');
    expect(fileOwner(file({ owner: 'chipo@example.org' }))).toBe('chipo@example.org');
    expect(fileSize(file({ size: 0 }))).toBe('');
    expect(fileSize(file({ size: 2048 }))).toBe('2.0 KB');
  });
});
