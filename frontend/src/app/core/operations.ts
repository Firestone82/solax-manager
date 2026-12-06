import { computed, inject, Injectable, signal } from '@angular/core';
import { ApiService } from './api.service';
import { DashboardStore } from './dashboard.store';
import { Accepted, Operation } from './models';

const POLL_MS = 700;

/**
 * Actions started from the dashboard that reach the inverter. The server answers at once and
 * carries on in the background; this follows it step by step - connecting to the cloud,
 * sending the command, waiting for the inverter - for the progress dialog, and refreshes the
 * dashboard when it ends.
 */
@Injectable({ providedIn: 'root' })
export class OperationService {
  private readonly api = inject(ApiService);
  private readonly store = inject(DashboardStore);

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
      this.current.set(operation);
      if (operation.state !== 'RUNNING') {
        await this.store.refresh();
        if (operation.state === 'DONE') {
          // a success needs no click to go away
          setTimeout(() => {
            if (this.current()?.id === operation.id) this.current.set(null);
          }, 2500);
        }
        return operation;
      }
      await new Promise((resolve) => setTimeout(resolve, POLL_MS));
    }
  }

  close(): void {
    if (this.running()) this.hidden.set(true);
    else this.current.set(null);
  }

  private fail(title: string, message: string): void {
    const now = new Date().toISOString();
    this.current.set({ id: '', title, startedAt: now, finishedAt: now, state: 'FAILED', message,
      steps: [{ text: 'Odesílám požadavek na server', state: 'FAILED', at: now }] });
  }
}
