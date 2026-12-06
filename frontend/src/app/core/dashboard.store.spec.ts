import { TestBed } from '@angular/core/testing';
import { ApiService } from './api.service';
import { DashboardStore, FAST_MINUTES, FAST_SECONDS } from './dashboard.store';

describe('DashboardStore refresh pace', () => {
  beforeEach(() => vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date'] }));
  afterEach(() => vi.useRealTimers());

  it('refreshes every minute, every ten seconds for a while after a change, then slows down again', async () => {
    const api = { config: vi.fn().mockResolvedValue({ zone: 'Europe/Prague', refreshSeconds: 60, allowControl: true }) };
    TestBed.configureTestingModule({ providers: [{ provide: ApiService, useValue: api }] });
    const store = TestBed.inject(DashboardStore);
    const refresh = vi.spyOn(store, 'refresh').mockResolvedValue();

    await store.start();
    expect(store.interval()).toBe(60);
    expect(store.nextRefreshAt()! - Date.now()).toBe(60_000);

    store.boost();
    expect(store.interval()).toBe(FAST_SECONDS);
    expect(store.nextRefreshAt()! - Date.now()).toBe(FAST_SECONDS * 1000);

    refresh.mockClear();
    await vi.advanceTimersByTimeAsync(FAST_SECONDS * 1000);
    expect(refresh).toHaveBeenCalledTimes(1);

    // after the fast minutes it is back to a minute
    await vi.advanceTimersByTimeAsync(FAST_MINUTES * 60_000);
    expect(store.interval()).toBe(60);

    store.stop();
  });
});
