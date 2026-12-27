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

/**
 * Identifies what a person can edit: the form's own fields, since a changed form reports only those and not the
 * record's id, version or dates. HTML fields show what client scripts fill in, so they are left out, and an empty
 * value is the same as none. A tick is the same whether stored as true/false (the record) or 1/0 (the form).
 */
export const buildDocumentRecordFingerprint = (
  record: Record<string, unknown> | null | undefined,
  fields: readonly { fieldname: string; fieldtype: string }[]
): string => {
  const values = normalizeDocumentRecordForForm(record) ?? {};
  const edited = fields
    .filter(field => field.fieldtype.toLowerCase() !== 'html')
    .map(field => [field.fieldname, field.fieldtype === 'Check' ? tickedOrNone(values[field.fieldname]) : values[field.fieldname]] as const)
    .filter(([, value]) => value !== undefined && value !== null && value !== '');
  return JSON.stringify(normalizeForFingerprint(Object.fromEntries(edited)));
};


/** A Check value as 1 when ticked, or none, so true/1/'1' match and an unticked box matches a missing one. */
function tickedOrNone(value: unknown): 1 | undefined {
  return value === true || value === 1 || value === '1' || value === 'true' ? 1 : undefined;
}
