import { Injectable, computed, signal } from '@angular/core';
import { Observable, defer, of } from 'rxjs';

type OverlayTone = 'error' | 'info' | 'success';

interface OverlayToast {
  id: number;
  title: string;
  message: string;
  tone: OverlayTone;
}

@Injectable({ providedIn: 'root' })
export class OverlayManagerService {
  private readonly items = signal<OverlayToast[]>([]);
  private nextId = 1;

  readonly toasts = computed(() => this.items());

  showInfo(title: string, message: string): void {
    this.push(title, message, 'info');
  }

  showSuccess(title: string, message: string): void {
    this.push(title, message, 'success');
  }

  showError(title: string, message: string): void {
    this.push(title, message, 'error');
  }

  dismiss(id: number): void {
    this.items.update(current => current.filter(item => item.id !== id));
  }

  confirm(message: string): Observable<boolean> {
    return defer(() => of(typeof window === 'undefined' ? false : window.confirm(message)));
  }

  private push(title: string, message: string, tone: OverlayTone): void {
    const id = this.nextId++;
    this.items.update(current => [...current, { id, title, message, tone }]);
    setTimeout(() => this.dismiss(id), 5000);
  }
}
