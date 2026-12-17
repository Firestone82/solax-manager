import { TestBed } from '@angular/core/testing';
import { ApiService } from '../../core/api.service';
import { DashboardStore } from '../../core/dashboard.store';
import { setZone } from '../../core/format';
import { Anomaly, StatsDay, StatsRange } from '../../core/models';
import { StatsPage } from './stats.page';

function finding(day: string, title: string): Anomaly {
  return {
    day, title, kind: 'SOC_JUMP', severity: 'WARNING',
    start: day + 'T09:00:00Z', end: day + 'T09:05:00Z', detail: 'Measured battery detail',
  };
}

describe('Statistics alerts', () => {
  beforeEach(() => {
    setZone('Europe/Prague');
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date('2026-12-17T12:00:00Z'));
  });

  afterEach(() => vi.useRealTimers());

  it('previews mixed alerts and shows battery details for the chart day alone', async () => {
    const recent = finding('2026-12-14', 'Recent battery warning');
    const older = finding('2026-10-10', 'Older battery warning');
    const range: StatsRange = {
      from: '2026-11-18', to: '2026-12-17', days: [], currency: 'CZK', battery: [],
      checksEnabled: true, batteryCapacity: 11.6, anomalies: [recent],
      failures: [
        { id: 1, latest: '2026-12-17T09:00:00Z', module: 'modbus', title: 'Modbus connection failed', detail: 'No answer', count: 2 },
        { id: 2, latest: '2026-12-17T08:00:00Z', module: 'charging', title: 'Charging failed', detail: null, count: 1 },
        { id: 3, latest: '2026-12-17T07:00:00Z', module: 'selling', title: 'Discharging failed', detail: null, count: 1 },
      ],
    };
    const dayData: Record<string, StatsDay> = {
      '2026-12-14': { samples: [], anomalies: [recent] },
      '2026-10-10': { samples: [], anomalies: [older] },
    };
    const api = {
      dailyStats: vi.fn().mockResolvedValue(range),
      statsDay: vi.fn((day: string) => Promise.resolve(dayData[day] ?? { samples: [], anomalies: [] })),
    };
    const store = { overview: () => null, markAnomaliesSeen: vi.fn(), historyFrom: () => '2026-01-01' };
    TestBed.configureTestingModule({
      providers: [{ provide: ApiService, useValue: api }, { provide: DashboardStore, useValue: store }],
    });
    const fixture = TestBed.createComponent(StatsPage);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const alerts = el.querySelector('.alerts')!;
    const curve = el.querySelector<HTMLElement>('#stats-curve')!;
    curve.scrollIntoView = vi.fn();

    expect(alerts.querySelectorAll('li')).toHaveLength(3);
    expect(alerts.querySelector('summary')?.textContent).toContain('Modbus connection failed');
    expect(alerts.querySelector('summary')?.textContent).toContain('2×');
    expect(alerts.textContent).toContain('Discharging failed');
    expect(curve.querySelector('.day-alerts')).toBeNull();

    alerts.querySelector<HTMLButtonElement>('.alert-actions button')!.click();
    await fixture.whenStable();
    const batteryAlert = alerts.querySelector<HTMLButtonElement>('.battery-alert')!;
    expect(batteryAlert.textContent).toContain(recent.title);
    expect(alerts.textContent).not.toContain(recent.detail);
    batteryAlert.click();
    await fixture.whenStable();
    expect(api.statsDay).toHaveBeenLastCalledWith(recent.day);
    expect(curve.querySelector('.day-alert[aria-pressed="true"]')?.textContent).toContain(recent.detail);

    const picker = curve.querySelector<HTMLInputElement>('input[type="date"]')!;
    picker.value = older.day;
    picker.dispatchEvent(new Event('change'));
    await fixture.whenStable();
    expect(api.statsDay).toHaveBeenLastCalledWith(older.day);
    expect(curve.querySelector('.day-alerts')?.textContent).toContain(older.title);
    expect(curve.textContent).not.toContain(recent.title);
  });
});
