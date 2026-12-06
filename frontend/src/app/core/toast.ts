import { Injectable, signal } from '@angular/core';

export type ToastKind = 'success' | 'info' | 'warning' | 'error';

export interface Toast {
  id: number;
  kind: ToastKind;
  title: string;
  message?: string;
}

/**
 * The answers to what the user did, and warnings and errors: a title with an icon and, below a
 * line, the message. Shown for a moment at the top of the screen.
 */
@Injectable({ providedIn: 'root' })
export class ToastService {
  readonly toasts = signal<Toast[]>([]);
  private nextId = 1;

  success(title: string, message?: string): void {
    this.show('success', title, message);
  }

  info(title: string, message?: string): void {
    this.show('info', title, message);
  }

  warning(title: string, message?: string): void {
    this.show('warning', title, message, 8000);
  }

  /** Errors stay longer - they usually need reading. */
  error(title: string, message?: string): void {
    this.show('error', title, message, 10_000);
  }

  show(kind: ToastKind, title: string, message?: string, ms = 5000): void {
    const toast: Toast = { id: this.nextId++, kind, title, message: message ? sentence(message) : undefined };
    // the newest on top, at most four at a time
    this.toasts.update((list) => [toast, ...list].slice(0, 4));
    setTimeout(() => this.dismiss(toast.id), ms);
  }

  dismiss(id: number): void {
    this.toasts.update((list) => list.filter((t) => t.id !== id));
  }
}

/** "cloud odmítl" -> "Cloud odmítl." */
function sentence(text: string): string {
  const t = text.trim();
  if (!t) return t;
  const capital = t[0].toUpperCase() + t.slice(1);
  return /[.!?…]$/.test(capital) ? capital : `${capital}.`;
}
