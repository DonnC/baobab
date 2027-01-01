import { BaobabSystemStatus } from '../../data-access/models/baobab-api.models';

/**
 * The metadata form and page scripts read, as before: the server sends who, where and what once, and the permissions
 * come from the workspace status Desk already holds, rather than with every form.
 */
export const composeRuntimeMetadata = (
  metadata: Record<string, unknown>,
  status: BaobabSystemStatus | null
): Record<string, unknown> => {
  const permissions = { modules: status?.security?.modules ?? {}, documents: status?.security?.documents ?? {} };
  return {
    ...metadata,
    permissions: metadata['permissions'] ?? permissions,
    baobab: {
      currentUser: metadata['currentUser'],
      tenant: metadata['tenant'],
      permissions: metadata['permissions'] ?? permissions,
      module: metadata['module'],
      documentType: metadata['document_type'],
      ...((metadata['baobab'] as Record<string, unknown> | undefined) ?? {})
    }
  };
};
