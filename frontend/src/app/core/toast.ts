import { Injectable, signal } from '@angular/core';

export type ToastKind = 'success' | 'error' | 'info';

export interface Toast {
  id: number;
  text: string;
  kind: ToastKind;
}

/** Short notices about what an action did, shown for a moment in the corner of the screen. */
@Injectable({ providedIn: 'root' })
export class ToastService {
  readonly toasts = signal<Toast[]>([]);
  private nextId = 1;

  success(text: string): void {
    this.show(text, 'success');
  }

  /** Errors stay longer - they usually need reading. */
  error(text: string): void {
    this.show(text, 'error', 10_000);
  }

  info(text: string): void {
    this.show(text, 'info');
  }

  show(text: string, kind: ToastKind, ms = 5000): void {
    const toast = { id: this.nextId++, text, kind };
    // the newest on top, at most four at a time
    this.toasts.update((list) => [toast, ...list].slice(0, 4));
    setTimeout(() => this.dismiss(toast.id), ms);
  }

  dismiss(id: number): void {
    this.toasts.update((list) => list.filter((t) => t.id !== id));
  }
}
