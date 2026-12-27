import { Injectable } from '@angular/core';

/**
 * Where each list was last left (page, filters, search, sort), so a record's Back to list returns to that page rather
 * than the first. Kept for this browser tab only.
 */
@Injectable({ providedIn: 'root' })
export class ListPlaces {
  private readonly places = new Map<string, Record<string, string>>();

  remember(documentType: string, query: Record<string, string>): void {
    this.places.set(documentType, { ...query });
  }

  /** The list's last query, or none when it was left at its start. */
  of(documentType: string): Record<string, string> {
    return this.places.get(documentType) ?? {};
  }
}
