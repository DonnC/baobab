import { HttpErrorResponse, HttpResourceRequest, httpResource } from '@angular/common/http';
import { Signal, computed, linkedSignal } from '@angular/core';

import { BaobabDocument } from '../models/baobab-api.models';

const TOTAL_HEADER = 'X-Total-Count';
/** Sent when more records match than the server counts (it stops at 1,000); the total then reads that cap. */
const MORE_HEADER = 'X-Total-Count-More';

/** What a page shows about something it reads from the server. */
export interface PageResource<T> {
  /** The answer; null until it arrives and after a failure. */
  value: Signal<T | null>;
  /** Matching records across every page, when the server counted them. */
  total: Signal<number | null>;
  busy: Signal<boolean>;
  /** The failure in words, or an empty string. */
  error: Signal<string>;
  updated: Signal<Date | null>;
  reload: () => void;
}

export interface PageResourceOptions {
  /** Puts a failure in words for this page. */
  failure: (error: HttpErrorResponse) => string;
  /** Keeps showing the last answer while the next one loads, as when paging a list. */
  keep?: boolean;
}

interface Answer<T> { body: T; at: Date; total: number | null }

/**
 * The total a list response carries, or null when the storage cannot count or more match than the server counts,
 * so paging then goes on while pages come back full.
 */
export function totalCount(headers: { get(name: string): string | null } | undefined): number | null {
  return totalMore(headers) ? null : countedUpTo(headers);
}

/** Whether more records match than the server counted. */
export function totalMore(headers: { get(name: string): string | null } | undefined): boolean {
  return headers?.get(MORE_HEADER) === 'true';
}

/** The number in the total header, which is the cap when {@link totalMore} is true. */
export function countedUpTo(headers: { get(name: string): string | null } | undefined): number | null {
  const header = headers?.get(TOTAL_HEADER) ?? null;
  return header === null || !Number.isFinite(Number(header)) ? null : Number(header);
}

/**
 * Reads from the server whenever the request changes, and drops answers to earlier requests. No request, no read.
 * For pages that only show data; forms keep their own copy of what they edit.
 */
export function pageResource<T>(request: () => HttpResourceRequest | undefined, options: PageResourceOptions): PageResource<T> {
  const resource = httpResource(request, { parse: body => ({ body: body as T, at: new Date() }) });
  const answer = linkedSignal<{ loading: boolean; answer: Answer<T> | null }, Answer<T> | null>({
    source: () => ({
      loading: resource.status() === 'loading',
      answer: resource.hasValue() ? { ...resource.value(), total: totalCount(resource.headers()) } : null
    }),
    computation: (now, before) => now.loading && options.keep ? before?.value ?? null : now.answer
  });
  return {
    value: computed(() => answer()?.body ?? null),
    total: computed(() => answer()?.total ?? null),
    updated: computed(() => answer()?.at ?? null),
    busy: resource.isLoading,
    error: computed(() => {
      const error = resource.error();
      return error ? options.failure(error as HttpErrorResponse) : '';
    }),
    reload: () => { resource.reload(); }
  };
}

/** A page with a list and, when its address names one, a single record. */
export function recordPageResource(
  name: Signal<string>,
  requests: { record: (name: string) => HttpResourceRequest; list: () => HttpResourceRequest },
  options: PageResourceOptions
) {
  const one = pageResource<BaobabDocument>(() => name() ? requests.record(name()) : undefined, { failure: options.failure });
  const list = pageResource<BaobabDocument[]>(() => name() ? undefined : requests.list(), options);
  const shown = computed(() => name() ? one : list);
  return {
    record: one.value,
    rows: computed(() => list.value() ?? []),
    total: list.total,
    busy: computed(() => shown().busy()),
    error: computed(() => shown().error()),
    updated: computed(() => shown().updated()),
    reload: () => shown().reload()
  };
}
