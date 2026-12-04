import { provideRouter } from '@angular/router';
import { TestBed } from '@angular/core/testing';
import { computed } from '@angular/core';
import { ApiService } from '../../core/api.service';
import { DashboardStore } from '../../core/dashboard.store';
import { setZone } from '../../core/format';
import { Reports, SummaryRow } from '../../core/models';
import { plain, ReportsPage, totals } from './reports.page';

function row(date: string, values: Partial<SummaryRow> = {}): SummaryRow {
  return {
    date, yield: 0, consumption: 0, exportPriceGrid: 0, importGrid: 0, importSelf: 0, importCostGrid: 0, importCostSelf: 0,
    exportGrid: 0, exportSelf: 0, exportRevenueGrid: 0, exportRevenueSelf: 0, selfConsummated: 0, savings: 0, selfUsePercentage: 0,
    ...values,
  };
}

const REPORTS: Reports = {
  scheduled: true,
  nextRun: '2027-01-01T08:00:00Z',
  mail: true,
  recipients: 2,
  directory: '/data/reports',
  running: null,
  months: [
    { month: '2026-11', total: row('2026-11-01T00:00:00', { yield: 330, importGrid: 127.5, importSelf: 223.1, importCostGrid: 956.3, importCostSelf: 1213.1, exportGrid: 166.3, exportRevenueGrid: 1041.2, savings: 917.6 }), excel: true },
    { month: '2026-06', total: row('2026-06-01T00:00:00', { yield: 1100 }), excel: true },
    { month: '2025-11', total: row('2025-11-01T00:00:00', { yield: 280 }), excel: false },
  ],
  runs: [{ id: 1, month: '2026-11', trigger: 'SCHEDULE', email: true, startedAt: '2026-12-01T08:00:00Z', finishedAt: '2026-12-01T08:06:00Z', status: 'OK', step: null, message: 'výroba 330 kWh', emailsSent: 2 }],
};

describe('ReportsPage', () => {
  beforeEach(() => setZone('Europe/Prague'));

  it('adds up what the files leave to the reader', () => {
    const t = totals(REPORTS.months[0].total);
    expect(t.import).toBeCloseTo(350.6);
    expect(t.cost).toBeCloseTo(2169.4);
    expect(t.balance).toBeCloseTo(1041.2 - 2169.4 + 917.6);
  });

  it('finds months by their Czech name without diacritics, number or year', async () => {
    expect(plain('Červen')).toBe('cerven');

    const api = { reports: vi.fn().mockResolvedValue(REPORTS), report: vi.fn() };
    const store = { controllable: computed(() => true) };
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: ApiService, useValue: api }, { provide: DashboardStore, useValue: store }],
    });
    const fixture = TestBed.createComponent(ReportsPage);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const months = () => Array.from(el.querySelectorAll('table.months tbody th button.month')).map((b) => b.textContent!.trim());

    expect(months()).toEqual(['listopad 2026', 'červen 2026', 'listopad 2025']);
    expect(el.textContent).toContain('Celkem (3)');

    const search = el.querySelector<HTMLInputElement>('input.search')!;
    search.value = 'cerven';
    search.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(months()).toEqual(['červen 2026']);

    search.value = '11/2025';
    search.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect(months()).toEqual(['listopad 2025']);

    search.value = '';
    search.dispatchEvent(new Event('input'));
    // sorted by the yield, the highest first
    el.querySelectorAll<HTMLButtonElement>('table.months thead button')[1].click();
    await fixture.whenStable();
    expect(months()).toEqual(['červen 2026', 'listopad 2026', 'listopad 2025']);
  });
});
