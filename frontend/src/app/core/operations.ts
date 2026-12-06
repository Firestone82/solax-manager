import { computed, inject, Injectable, signal } from '@angular/core';
import { ApiService } from './api.service';
import { DashboardStore } from './dashboard.store';
import { Accepted, Operation } from './models';
import { ToastService } from './toast';

const POLL_MS = 700;

/**
 * Actions started from the dashboard that reach the inverter. The server answers at once and
 * carries on in the background; this follows it step by step - connecting to the cloud,
 * sending the command, waiting for the inverter - for the progress dialog. When it ends the
 * dialog closes, the result comes as a toast and the dashboard is refreshed.
 */
@Injectable({ providedIn: 'root' })
export class OperationService {
  private readonly api = inject(ApiService);
  private readonly store = inject(DashboardStore);
  private readonly toast = inject(ToastService);

  /** The one the dialog shows. */
  readonly current = signal<Operation | null>(null);
  /** The dialog was closed while the action still runs. */
  readonly hidden = signal(false);
  readonly running = computed(() => this.current()?.state === 'RUNNING');

  /**
   * Starts an action and follows it to its end.
   *
   * @return the finished operation, or null when the server gave nothing to follow
   */
  async run(title: string, start: () => Promise<Accepted>): Promise<Operation | null> {
    this.hidden.set(false);
    this.store.boost();
    this.current.set({ id: '', title, startedAt: new Date().toISOString(), finishedAt: null, state: 'RUNNING', message: null,
      steps: [{ text: 'Odesílám požadavek na server', state: 'RUNNING', at: new Date().toISOString() }] });

    let accepted: Accepted;
    try {
      accepted = await start();
    } catch (e) {
      this.fail(title, (e as Error).message);
      throw e;
    }

    if (!accepted.operationId) {
      this.current.set(null);
      this.toast.success(title, accepted.message);
      await this.store.refresh();
      return null;
    }

    for (;;) {
      let operation: Operation;
      try {
        operation = await this.api.operation(accepted.operationId);
      } catch (e) {
        this.fail(title, (e as Error).message);
        return null;
      }
      if (operation.state !== 'RUNNING') {
        this.current.set(null);
        this.hidden.set(false);
        if (operation.state === 'DONE') this.toast.success(operation.title, operation.message ?? undefined);
        else this.toast.error(`${operation.title} se nepodařilo`, operation.message ?? undefined);
        await this.store.refresh();
        return operation;
      }
      this.current.set(operation);
      await new Promise((resolve) => setTimeout(resolve, POLL_MS));
    }
  }

  /** Hides the dialog; the action goes on and its result still comes as a toast. */
  close(): void {
    if (this.running()) this.hidden.set(true);
    else this.current.set(null);
  }

  private fail(title: string, message: string): void {
    this.current.set(null);
    this.hidden.set(false);
    this.toast.error(`${title} se nepodařilo`, message);
  }
}
