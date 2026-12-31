import { composeRuntimeMetadata } from './runtime-metadata.helper';

describe('Script metadata', () => {
  it('keeps both permission paths scripts read, taken from the workspace status', () => {
    const status = { security: { modules: { task: { access: true } }, documents: { Project: { write: false } } } } as never;
    const metadata = composeRuntimeMetadata({ currentUser: { email: 'a@b.c' }, tenant: { id: 't' }, document_type: 'Task', module: 'task' }, status);
    expect((metadata['permissions'] as any).documents.Project.write).toBe(false);
    expect((metadata['baobab'] as any).permissions.modules.task.access).toBe(true);
    expect((metadata['baobab'] as any).documentType).toBe('Task');
    expect((metadata['baobab'] as any).currentUser.email).toBe('a@b.c');
  });
});
