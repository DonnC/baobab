/** Two letters for an avatar: "jane.doe@example.org" gives "JD", "developer@baobab.local" gives "DE". */
export const initials = (who: string | null | undefined): string => {
  const local = (who ?? '').trim().split('@')[0];
  const parts = local.split(/[\s._-]+/).filter(Boolean);
  if (parts.length === 0) {
    return '?';
  }
  const letters = parts.length > 1 ? parts[0][0] + parts[1][0] : parts[0].slice(0, 2);
  return letters.toUpperCase();
};
