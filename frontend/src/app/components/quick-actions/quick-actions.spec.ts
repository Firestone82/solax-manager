import { computed, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ApiService } from '../../core/api.service';
import { DashboardStore } from '../../core/dashboard.store';
import { setZone } from '../../core/format';
import { QuickActions } from './quick-actions';

describe('QuickActions', () => {
  beforeEach(() => setZone('Europe/Prague'));

  it('shows the persistent mode in force as a state that cannot be picked again', async () => {
    const api = { setWorkMode: vi.fn().mockResolvedValue({ message: 'ok' }) };
    const store = {
      overview: signal({
        mode: { persistent: 'FEED_IN_PRIORITY', window: null },
        session: null,
        inverter: { snapshot: { remoteControl: false } },
        lastModeChange: { ts: '2026-12-04T09:05:00Z', to: 'FEED_IN_PRIORITY', origin: 'battery' },
      }),
      config: signal({ allowControl: true }),
      controllable: computed(() => true),
      currentDay: signal('2026-12-04'),
      refresh: vi.fn(),
    };
    TestBed.configureTestingModule({
      providers: [{ provide: DashboardStore, useValue: store }, { provide: ApiService, useValue: api }],
    });
    const fixture = TestBed.createComponent(QuickActions);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;

    const current = el.querySelector<HTMLButtonElement>('button.current[aria-pressed="true"]')!;
    expect(current.textContent).toContain('Priorita dodávky');
    expect(current.disabled).toBe(true);
    expect(el.querySelector('.state')!.textContent).toContain('od 10:05, hlídač baterie');

    const others = Array.from(el.querySelectorAll<HTMLButtonElement>('.group:first-of-type button[aria-pressed="false"]'));
    expect(others.map((b) => b.textContent!.trim())).toEqual(['Vlastní spotřeba', 'Záloha']);
    expect(others.every((b) => !b.disabled)).toBe(true);
  });
});
