const CHILD_DOCUMENT_PAYLOAD_KEYS = ['data', 'additionalData'] as const;

type UnknownRecord = Record<string, unknown>;

const isRecord = (value: unknown): value is UnknownRecord =>
  typeof value === 'object' && value !== null && !Array.isArray(value);

const hasChildDocumentPayload = (value: UnknownRecord): boolean =>
  CHILD_DOCUMENT_PAYLOAD_KEYS.some(key => isRecord(value[key]));

const sortRecord = (value: UnknownRecord): UnknownRecord =>
  Object.keys(value)
    .sort()
    .reduce<UnknownRecord>((accumulator, key) => {
      accumulator[key] = normalizeForFingerprint(value[key]);
      return accumulator;
    }, {});

function normalizeValue(value: unknown): unknown {
  if (Array.isArray(value)) {
    return value.map(normalizeValue);
  }

  if (!isRecord(value)) {
    return value;
  }

  if (hasChildDocumentPayload(value)) {
    const mergedPayload = CHILD_DOCUMENT_PAYLOAD_KEYS.reduce<UnknownRecord>((accumulator, key) => {
      const payload = value[key];
      if (isRecord(payload)) {
        Object.assign(accumulator, normalizeValue(payload) as UnknownRecord);
      }
      return accumulator;
    }, {});

    if (value['id'] !== undefined) {
      mergedPayload['id'] = value['id'];
    }
    if (value['name'] !== undefined) {
      mergedPayload['name'] = value['name'];
    }

    return mergedPayload;
  }

  return Object.fromEntries(
    Object.entries(value).map(([key, entry]) => [key, normalizeValue(entry)])
  );
}

function normalizeForFingerprint(value: unknown): unknown {
  if (Array.isArray(value)) {
    return value.map(normalizeForFingerprint);
  }

  if (!isRecord(value)) {
    return value;
  }

  return sortRecord(value);
}

export const normalizeDocumentRecordForForm = (
  record: Record<string, unknown> | null | undefined
): Record<string, unknown> | null => {
  if (!record) {
    return null;
  }

  return normalizeValue(record) as Record<string, unknown>;
};

export const buildDocumentRecordFingerprint = (
  record: Record<string, unknown> | null | undefined
): string => JSON.stringify(normalizeForFingerprint(normalizeDocumentRecordForForm(record) ?? {}));

