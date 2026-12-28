import { Injectable } from '@angular/core';

/**
 * The signed-in browser session as a number that changes whenever a session ends. Anything that keeps
 * account data registers what it forgets with {@link onEnd}, and an answer that started under an earlier
 * session is dropped with {@link isCurrent}, so one person's data never shows after another signs in.
 *
 * ```ts
 * const session = this.session.current();
 * const page = await firstValueFrom(this.http.get<Page>(url));
 * if (!this.session.isCurrent(session)) return; // signed out meanwhile
 * ```
 */
@Injectable({ providedIn: 'root' })
export class BrowserSession {
  private generation = 0;
  private readonly forgetters = new Set<() => void>();

  current(): number { return this.generation; }

  isCurrent(generation: number): boolean { return generation === this.generation; }

  /** Runs when the session ends (sign-out, expiry or another sign-in); returns a function that stops it. */
  onEnd(forget: () => void): () => void {
    this.forgetters.add(forget);
    return () => this.forgetters.delete(forget);
  }

  /** Ends the session: later answers to earlier requests are ignored, and every registered store forgets. */
  end(): void {
    this.generation++;
    for (const forget of [...this.forgetters]) {
      try { forget(); } catch { /* one store failing must not keep another's data */ }
    }
  }
}
