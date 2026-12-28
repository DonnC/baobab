/**
 * A suggested table replaces its rows, but the assistant only sends the cells it was shown. A suggested row that names
 * an existing row's id keeps that row's other cells, such as ones hidden from the assistant, so applying a suggestion
 * never erases them.
 */
export function mergeSuggestedRows(values: Record<string, unknown>, current: (field: string) => unknown): Record<string, unknown> {
  // A suggestion can add rows and change the rows it names, by id or row name. It never removes a row or the cells a
  // suggested row does not mention, so values hidden from the assistant are not erased; people remove rows themselves.
  const merged: Record<string, unknown> = { ...values };
  for (const [field, value] of Object.entries(values)) {
    const existing = current(field);
    if (!Array.isArray(value) || !Array.isArray(existing)) continue;
    const key = (row: Record<string, unknown>) => row['id'] ?? row['name'];
    const byKey = new Map<string, Record<string, unknown>>();
    for (const row of existing) {
      if (!row || typeof row !== 'object') continue;
      const cells = row as Record<string, unknown>;
      for (const k of [cells['id'], cells['name']]) if (k != null) byKey.set(String(k), cells);
    }
    const used = new Set<Record<string, unknown>>();
    const rows = value.map(row => {
      if (!row || typeof row !== 'object') return row;
      const k = key(row as Record<string, unknown>);
      const before = k == null ? undefined : byKey.get(String(k));
      if (!before) return row;
      used.add(before);
      return { ...before, ...(row as Record<string, unknown>), id: before['id'] ?? (row as Record<string, unknown>)['id'] };
    });
    for (const row of existing) if (row && typeof row === 'object' && !used.has(row as Record<string, unknown>)) rows.push(row);
    merged[field] = rows;
  }
  return merged;
}
