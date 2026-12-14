import { BaobabSystemStatus } from '../../data-access/models/baobab-api.models';
import { isWorkspaceBuilder } from './workspace-catalog.helper';

const permission = (design: boolean) => ({ access: true, read: true, create: true, write: true, delete: false, design });
const status = (modules: Record<string, boolean>, documents: Record<string, boolean>) => ({
  security: {
    modules: Object.fromEntries(Object.entries(modules).map(([id, design]) => [id, { access: true, design }])),
    documents: Object.fromEntries(Object.entries(documents).map(([id, design]) => [id, permission(design)]))
  }
}) as unknown as BaobabSystemStatus;

describe('Workspace builder check', () => {
  it('treats a plain user who can read and write records as not a builder', () => {
    expect(isWorkspaceBuilder(status({ core: false, task: false }, { Task: false, ClientScript: false }))).toBeFalse();
  });
  it('treats anyone who can design a module or a document as a builder', () => {
    expect(isWorkspaceBuilder(status({ core: true }, {}))).toBeTrue();
    expect(isWorkspaceBuilder(status({ core: false }, { Task: true }))).toBeTrue();
  });
  it('hides builder tools before the status has loaded', () => {
    expect(isWorkspaceBuilder(null)).toBeFalse();
  });
});
