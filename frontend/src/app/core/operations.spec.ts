import { TestBed } from '@angular/core/testing';
import { ApiService } from './api.service';
import { DashboardStore } from './dashboard.store';
import { Operation } from './models';
import { OperationService } from './operations';
import { ToastService } from './toast';

function op(state: Operation['state'], steps: Operation['steps'], message: string | null = null): Operation {
  return { id: 'op-1', title: 'Zrušení prodeje', startedAt: '2026-12-05T11:00:00Z', finishedAt: null, state, message, steps };
}

describe('OperationService', () => {
  it('follows an action step by step until it ends, then refreshes the dashboard', async () => {
    const running = op('RUNNING', [{ text: 'Ukončuji dálkové řízení přes SolaX Cloud', state: 'RUNNING', at: '' }]);
    const done = op('DONE', [{ text: 'Ukončuji dálkové řízení přes SolaX Cloud', state: 'DONE', at: '' }], 'prodej zrušen a ukončen');
    const api = { operation: vi.fn().mockResolvedValueOnce(running).mockResolvedValueOnce(done) };
    const store = { refresh: vi.fn().mockResolvedValue(undefined), boost: vi.fn() };
    TestBed.configureTestingModule({ providers: [{ provide: ApiService, useValue: api }, { provide: DashboardStore, useValue: store }] });
    const ops = TestBed.inject(OperationService);

    const result = ops.run('Zrušení prodeje', () => Promise.resolve({ accepted: true, message: 'Ruším prodej', operationId: 'op-1' }));
    // the dialog shows something at once
    expect(ops.running()).toBe(true);
    expect(ops.current()?.title).toBe('Zrušení prodeje');

    const finished = await result;
    expect(finished?.state).toBe('DONE');
    // the dialog closes by itself, the result comes as a toast
    expect(ops.current()).toBeNull();
    const toast = TestBed.inject(ToastService).toasts()[0];
    expect(toast).toMatchObject({ kind: 'success', title: 'Zrušení prodeje', message: 'Prodej zrušen a ukončen.' });
    expect(api.operation).toHaveBeenCalledTimes(2);
    expect(store.refresh).toHaveBeenCalled();
    expect(ops.running()).toBe(false);
  });

  it('shows a refused request as a failed action', async () => {
    TestBed.configureTestingModule({
      providers: [{ provide: ApiService, useValue: { operation: vi.fn() } }, { provide: DashboardStore, useValue: { refresh: vi.fn(), boost: vi.fn() } }],
    });
    const ops = TestBed.inject(OperationService);

    await expect(ops.run('Trvalý režim → Záloha', () => Promise.reject(new Error('Ovládání je vypnuté')))).rejects.toThrow();
    expect(ops.current()).toBeNull();
    expect(TestBed.inject(ToastService).toasts()[0]).toMatchObject({ kind: 'error', message: 'Ovládání je vypnuté.' });
  });
});
