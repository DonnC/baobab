import { DIAGNOSTIC_TEXT_LIMIT } from './diagnostic-text.helper';
export interface NormalizedVersionChange {
  field: string;
  oldValue: unknown;
  newValue: unknown;
}

export type CodeDiffLineType = 'added' | 'removed' | 'unchanged';

export interface CodeDiffLine {
  type: CodeDiffLineType;
  lineNumber: number | null;
  content: string;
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

const MAX_DIFF_CELLS = 250_000;
const omittedCodeDiff = (): CodeDiffLine[] => [{type:'unchanged',lineNumber:null,content:'Code diff preview omitted because the change is too large.'}];

export function buildCodeDiff(oldValue: unknown, newValue: unknown): CodeDiffLine[] {
  if ([oldValue,newValue].some(value => typeof value === 'string' && value.length > DIAGNOSTIC_TEXT_LIMIT)) return omittedCodeDiff();
  const oldLines = toCodeLines(oldValue);
  const newLines = toCodeLines(newValue);
  if ((oldLines.length+1)*(newLines.length+1) > MAX_DIFF_CELLS) return omittedCodeDiff();
  const table = buildLcsTable(oldLines, newLines);
  const lines: CodeDiffLine[] = [];
  let oldIndex = 0;
  let newIndex = 0;

  while (oldIndex < oldLines.length || newIndex < newLines.length) {
    if (oldIndex < oldLines.length && newIndex < newLines.length && oldLines[oldIndex] === newLines[newIndex]) {
      lines.push({
        type: 'unchanged',
        lineNumber: newIndex + 1,
        content: oldLines[oldIndex]
      });
      oldIndex += 1;
      newIndex += 1;
      continue;
    }

    if (newIndex < newLines.length && (oldIndex === oldLines.length || table[oldIndex][newIndex + 1] >= table[oldIndex + 1][newIndex])) {
      lines.push({
        type: 'added',
        lineNumber: newIndex + 1,
        content: newLines[newIndex]
      });
      newIndex += 1;
      continue;
    }

    if (oldIndex < oldLines.length) {
      lines.push({
        type: 'removed',
        lineNumber: oldIndex + 1,
        content: oldLines[oldIndex]
      });
      oldIndex += 1;
    }
  }

  return compactUnchangedLines(lines);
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

function toCodeLines(value: unknown): string[] {
  if (value === null || value === undefined) {
    return [];
  }

  const text = typeof value === 'string' ? value : JSON.stringify(value, null, 2);
  return text.replace(/\r\n/g, '\n').replace(/\r/g, '\n').split('\n');
}

function buildLcsTable(oldLines: string[], newLines: string[]): number[][] {
  const table = Array.from({ length: oldLines.length + 1 }, () => Array(newLines.length + 1).fill(0));

  for (let oldIndex = oldLines.length - 1; oldIndex >= 0; oldIndex -= 1) {
    for (let newIndex = newLines.length - 1; newIndex >= 0; newIndex -= 1) {
      table[oldIndex][newIndex] = oldLines[oldIndex] === newLines[newIndex]
        ? table[oldIndex + 1][newIndex + 1] + 1
        : Math.max(table[oldIndex + 1][newIndex], table[oldIndex][newIndex + 1]);
    }
  }

  return table;
}

function compactUnchangedLines(lines: CodeDiffLine[]): CodeDiffLine[] {
  const changeIndexes = lines
    .map((line, index) => line.type === 'unchanged' ? -1 : index)
    .filter(index => index >= 0);

  if (changeIndexes.length === 0 || lines.length <= 12) {
    return lines;
  }

  const visibleIndexes = new Set<number>();
  for (const index of changeIndexes) {
    for (let offset = -2; offset <= 2; offset += 1) {
      const candidate = index + offset;
      if (candidate >= 0 && candidate < lines.length) {
        visibleIndexes.add(candidate);
      }
    }
  }

  const result: CodeDiffLine[] = [];
  let previousVisible = -1;
  for (const index of [...visibleIndexes].sort((left, right) => left - right)) {
    if (previousVisible >= 0 && index > previousVisible + 1) {
      result.push({
        type: 'unchanged',
        lineNumber: null,
        content: `... ${index - previousVisible - 1} unchanged line${index - previousVisible - 1 === 1 ? '' : 's'} ...`
      });
    }
    result.push(lines[index]);
    previousVisible = index;
  }

  return result;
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
