import { Injectable, computed, signal } from '@angular/core';
import { Observable, Subject } from 'rxjs';

type OverlayTone = 'error' | 'info' | 'success';

interface OverlayToast {
  id: number;
  title: string;
  message: string;
  tone: OverlayTone;
  /** Finds what the server recorded, for people to pass on. */
  reference?: string;
  /** What kind of error it is, such as `BB-32`. */
  code?: string;
}

interface OverlayConfirmState {
  title: string;
  message: string;
}

const TOAST_MS = 5000;
/** Long enough to copy or write down a reference. */
const REFERENCE_TOAST_MS = 30000;

/** Asks for confirmation and shows short messages. `<bb-overlay-outlet />`, once in the app, draws them. */
@Injectable({ providedIn: 'root' })
export class BbOverlay {
  private readonly items = signal<OverlayToast[]>([]);
  private readonly confirmDialog = signal<OverlayConfirmState | null>(null);
  private confirmSubject: Subject<boolean> | null = null;
  private nextId = 1;

  readonly toasts = computed(() => this.items());
  readonly confirmState = computed(() => this.confirmDialog());

  showInfo(title: string, message: string): void {
    this.push(title, message, 'info');
  }

  showSuccess(title: string, message: string): void {
    this.push(title, message, 'success');
  }

  showError(title: string, message: string, reference?: string, code?: string): void {
    this.push(title, message, 'error', reference, code);
  }

  dismiss(id: number): void {
    this.items.update(current => current.filter(item => item.id !== id));
  }

  confirm(message: string, title = 'Confirm Action'): Observable<boolean> {
    this.resolveConfirm(false);
    const subject = new Subject<boolean>();
    this.confirmSubject = subject;
    this.confirmDialog.set({ title, message });
    return subject.asObservable();
  }

  resolveConfirm(confirmed: boolean): void {
    const subject = this.confirmSubject;
    this.confirmSubject = null;
    this.confirmDialog.set(null);
    if (!subject) {
      return;
    }

    subject.next(confirmed);
    subject.complete();
  }

  private push(title: string, message: string, tone: OverlayTone, reference?: string, code?: string): void {
    const id = this.nextId++;
    this.items.update(current => [...current, { id, title, message, tone, reference, code }]);
    setTimeout(() => this.dismiss(id), reference ? REFERENCE_TOAST_MS : TOAST_MS);
  }
}
