export interface NormalizedVersionChange {
  field: string;
  oldValue: unknown;
  newValue: unknown;
}

const VERSION_COLLECTION_LABEL = 'Table changed';

export function normalizeVersionChangesPayload(value: unknown): NormalizedVersionChange[] {
  const parsed = typeof value === 'string' ? parseVersionString(value) : value;

  if (Array.isArray(parsed)) {
    return parsed.map((entry, index) => {
      const record = entry as Record<string, unknown>;
      return {
        field: String(record['field'] ?? record['fieldname'] ?? record['field_name'] ?? `change_${index + 1}`),
        oldValue: record['old'] ?? record['old_value'] ?? record['from'] ?? '',
        newValue: record['new'] ?? record['new_value'] ?? record['to'] ?? ''
      };
    });
  }

  if (!parsed || typeof parsed !== 'object') {
    return [];
  }

  return Object.entries(parsed as Record<string, unknown>).map(([field, change]) => {
    const record = change && typeof change === 'object' ? change as Record<string, unknown> : {};
    return {
      field,
      oldValue: record['old'] ?? record['old_value'] ?? record['from'] ?? '',
      newValue: record['new'] ?? record['new_value'] ?? record['to'] ?? ''
    };
  });
}

export function formatVersionChangeValue(value: unknown): string {
  if (value === null || value === undefined || value === '') {
    return 'empty';
  }

  if (Array.isArray(value)) {
    return VERSION_COLLECTION_LABEL;
  }

  if (typeof value === 'string') {
    const trimmed = value.trim();
    if (trimmed.startsWith('data:image/')) {
      return 'Signature updated';
    }

    if (looksLikeCollectionPayload(trimmed)) {
      return VERSION_COLLECTION_LABEL;
    }

    if (trimmed.length > 160) {
      return `${trimmed.slice(0, 157)}...`;
    }

    return trimmed;
  }

  if (typeof value === 'object') {
    const record = value as Record<string, unknown>;
    if ('fileId' in record || 'url' in record || 'downloadUrl' in record || 'name' in record) {
      return 'Attachment updated';
    }
    if ('data' in record || 'additionalData' in record) {
      return VERSION_COLLECTION_LABEL;
    }
    return 'Value updated';
  }

  return String(value);
}

function parseVersionString(value: string): unknown {
  const trimmed = value.trim();
  if (!trimmed) {
    return [];
  }

  try {
    return JSON.parse(trimmed);
  } catch {
    return parseJavaStyleMap(trimmed);
  }
}

function looksLikeCollectionPayload(value: string): boolean {
  if (!value.startsWith('[')) {
    return false;
  }

  try {
    return Array.isArray(JSON.parse(value));
  } catch {
    return false;
  }
}

function parseJavaStyleMap(value: string): Record<string, { old: string; new: string }> | [] {
  if (!value.startsWith('{') || !value.endsWith('}')) {
    return [];
  }

  const content = value.slice(1, -1).trim();
  if (!content) {
    return [];
  }

  const changes: Record<string, { old: string; new: string }> = {};
  for (const entry of splitTopLevel(content)) {
    const separatorIndex = entry.indexOf('=');
    if (separatorIndex <= 0) {
      continue;
    }

    const field = entry.slice(0, separatorIndex).trim();
    const rawChange = entry.slice(separatorIndex + 1).trim();
    if (!field || !rawChange.startsWith('{') || !rawChange.endsWith('}')) {
      continue;
    }

    const parsedChange = parseJavaStyleChange(rawChange.slice(1, -1));
    if (!parsedChange) {
      continue;
    }

    changes[field] = parsedChange;
  }

  return Object.keys(changes).length > 0 ? changes : [];
}

function parseJavaStyleChange(value: string): { old: string; new: string } | null {
  const oldPrefix = 'old=';
  const newMarker = ', new=';
  const newPrefix = 'new=';
  const oldMarker = ', old=';
  const fromPrefix = 'from=';
  const toMarker = ', to=';

  if (value.startsWith(oldPrefix) && value.includes(newMarker)) {
    const newIndex = value.lastIndexOf(newMarker);
    return {
      old: value.slice(oldPrefix.length, newIndex).trim(),
      new: value.slice(newIndex + newMarker.length).trim()
    };
  }

  if (value.startsWith(newPrefix) && value.includes(oldMarker)) {
    const oldIndex = value.lastIndexOf(oldMarker);
    return {
      old: value.slice(oldIndex + oldMarker.length).trim(),
      new: value.slice(newPrefix.length, oldIndex).trim()
    };
  }

  if (value.startsWith(fromPrefix) && value.includes(toMarker)) {
    const toIndex = value.lastIndexOf(toMarker);
    return {
      old: value.slice(fromPrefix.length, toIndex).trim(),
      new: value.slice(toIndex + toMarker.length).trim()
    };
  }

  return null;
}

function splitTopLevel(value: string): string[] {
  const result: string[] = [];
  let depth = 0;
  let start = 0;

  for (let index = 0; index < value.length; index += 1) {
    const char = value[index];
    if (char === '{') {
      depth += 1;
      continue;
    }
    if (char === '}') {
      depth = Math.max(0, depth - 1);
      continue;
    }
    if (char === ',' && depth === 0) {
      result.push(value.slice(start, index).trim());
      start = index + 1;
    }
  }

  result.push(value.slice(start).trim());
  return result.filter(Boolean);
}
