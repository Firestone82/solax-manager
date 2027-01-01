import { provideRouter } from '@angular/router';
import { TestBed } from '@angular/core/testing';
import { computed } from '@angular/core';
import { ApiService } from '../../core/api.service';
import { DashboardStore } from '../../core/dashboard.store';
import { setZone } from '../../core/format';
import { ReportRun, Reports, SummaryRow } from '../../core/models';
import { breakdown, monthsCount, yearsCount, plain, ReportsPage, sumTotals, totals } from './reports.page';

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
  recipients: [
    { address: 'pavel@example.com', template: 'energy-report.html' },
    { address: 'rodina@example.com', template: 'energy-report-cs.html' },
  ],
  directory: '/data/reports',
  running: null,
  months: [
    { month: '2026-11', total: row('2026-11-01T00:00:00', { yield: 330, importGrid: 127.5, importSelf: 223.1, importCostGrid: 956.3, importCostSelf: 1213.1, exportGrid: 166.3, exportSelf: 8.1, exportRevenueGrid: 1041.2, savings: 917.6 }), surcharge: 1004.1, excel: true },
    { month: '2026-06', total: row('2026-06-01T00:00:00', { yield: 1100 }), surcharge: 0, excel: true },
    { month: '2025-11', total: row('2025-11-01T00:00:00', { yield: 280 }), surcharge: 0, excel: false },
  ],
  runs: [{ id: 1, month: '2026-11', trigger: 'SCHEDULE', email: true, startedAt: '2026-12-01T08:00:00Z', finishedAt: '2026-12-01T08:06:00Z', status: 'OK', step: null, message: 'výroba 330 kWh', emailsSent: 2, delivered: [], undelivered: [] }],
};

describe('ReportsPage', () => {
  beforeEach(() => {
    setZone('Europe/Prague');
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date('2026-12-05T10:00:00Z'));
  });

  afterEach(() => vi.useRealTimers());

  it('adds up what the files leave to the reader', () => {
    const t = totals(REPORTS.months[0].total, REPORTS.months[0].surcharge);
    expect(t.import).toBeCloseTo(350.6);
    expect(t.cost).toBeCloseTo(2169.4);
    expect(t.balance).toBeCloseTo(1041.2 - 2169.4 + 917.6);
    expect(sumTotals([t, t]).balance).toBeCloseTo(2 * t.balance);
  });

  it('works the self-use rate of a sum out from the sums, not by adding rates', () => {
    const a = totals(row('2026-06-01T00:00:00', { consumption: 100, selfConsummated: 80, selfUsePercentage: 80 }));
    const b = totals(row('2026-11-01T00:00:00', { consumption: 300, selfConsummated: 60, selfUsePercentage: 20 }));
    expect(sumTotals([a, b]).selfUse).toBeCloseTo(35);
    expect(monthsCount(1)).toBe('1 měsíc');
    expect(monthsCount(3)).toBe('3 měsíce');
    expect(monthsCount(11)).toBe('11 měsíců');
    expect(yearsCount(3)).toBe('3 roky');
    expect(yearsCount(5)).toBe('5 let');
  });

  it('shows the years and opens the months of one', async () => {
    const api = { reports: vi.fn().mockResolvedValue(REPORTS), report: vi.fn() };
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: ApiService, useValue: api }, { provide: DashboardStore, useValue: { controllable: computed(() => true) } }],
    });
    const fixture = TestBed.createComponent(ReportsPage);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const firstColumn = () => Array.from(el.querySelectorAll('table.months tbody th button.month')).map((b) => b.textContent!.trim());

    Array.from(el.querySelectorAll<HTMLButtonElement>('.segmented button')).find((b) => b.textContent!.includes('Po letech'))!.click();
    await fixture.whenStable();
    expect(firstColumn()).toEqual(['2026', '2025']);
    expect(el.querySelector('table.months tbody tr')!.textContent).toContain('2 měsíce');
    // 330 + 1100 kWh in 2026
    expect(el.querySelector('table.months tbody tr td')!.textContent).toMatch(/1\s430/);
    expect(el.textContent).toContain('Celkem (2 roky)');

    el.querySelector<HTMLButtonElement>('table.months tbody th button.month')!.click();
    await fixture.whenStable();
    expect(firstColumn()).toEqual(['listopad 2026', 'červen 2026']);
    expect(el.querySelector('.segmented button.on')!.textContent).toContain('Po měsících');
  });

  it('splits a value between the metered grid and the second supply, negative parts included', () => {
    const t = totals(row('2026-11-01T00:00:00', {
      importGrid: 127.5, importCostGrid: 956.3, importSelf: 223.1, importCostSelf: 1213.1,
      exportGrid: 10, exportRevenueGrid: -12.5, exportSelf: 3, exportRevenueSelf: 0, savings: 917.6,
    }), 1004.1);
    const b = breakdown(t);

    expect(b.revenue.map((p) => p.value)).toEqual([-12.5, 0]);
    expect(b.revenue[0].note).toContain('-1,25 Kč/kWh');
    expect(b.cost[1].note).toMatch(/1\s004,10\sKč příplatek/);
    expect(b.balance.map((p) => p.label)).toEqual(['měřená síť', 'druhá přípojka', 'úspora vlastní výrobou']);
    expect(b.balance.reduce((s, p) => s + p.value, 0)).toBeCloseTo(t.balance);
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

    // the current year first, all of them last
    const yearButtons = Array.from(el.querySelectorAll('.segmented[aria-label="Rok"] button')).map((b) => b.textContent!.trim());
    expect(yearButtons).toEqual(['2026', '2025', '2024', '2023', 'Vše']);
    expect(months()).toEqual(['listopad 2026', 'červen 2026']);

    Array.from(el.querySelectorAll<HTMLButtonElement>('.segmented button')).find((b) => b.textContent!.trim() === 'Vše')!.click();
    await fixture.whenStable();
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

  it('shows what a value is made of on hover', async () => {
    const api = { reports: vi.fn().mockResolvedValue(REPORTS), report: vi.fn() };
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: ApiService, useValue: api }, { provide: DashboardStore, useValue: { controllable: computed(() => true) } }],
    });
    const fixture = TestBed.createComponent(ReportsPage);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;

    // the November revenue cell
    const revenue = el.querySelectorAll('table.months tbody tr')[0].querySelectorAll<HTMLElement>('app-split .value')[3];
    revenue.dispatchEvent(new Event('mouseenter'));
    await fixture.whenStable();

    const tip = el.querySelector('.chart-tip')!;
    expect(tip.textContent).toContain('listopad 2026 – výnos');
    expect(tip.textContent).toContain('měřená síť');
    expect(tip.textContent).toContain('druhá přípojka');
    expect(tip.textContent).toContain('Celkem');
  });

  describe('mailing', () => {
    const [pavel, rodina] = REPORTS.recipients;
    const run = (id: number, values: Partial<ReportRun>): ReportRun => ({ ...REPORTS.runs[0], id, ...values });

    async function open(runs: ReportRun[]) {
      const api = {
        reports: vi.fn().mockResolvedValue({ ...REPORTS, runs }),
        report: vi.fn().mockResolvedValue({ month: '2026-11', total: REPORTS.months[0].total, surcharge: 0, daily: [], bestExportDays: [] }),
        reportExcelUrl: () => '/excel',
        sendReport: vi.fn().mockResolvedValue(REPORTS.runs[0]),
        runReport: vi.fn().mockResolvedValue(REPORTS.runs[0]),
      };
      TestBed.configureTestingModule({
        providers: [provideRouter([]), { provide: ApiService, useValue: api }, { provide: DashboardStore, useValue: { controllable: computed(() => true) } }],
      });
      const fixture = TestBed.createComponent(ReportsPage);
      await fixture.whenStable();
      const el = fixture.nativeElement as HTMLElement;
      const click = async (text: string, root: ParentNode = el) => {
        Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim().startsWith(text))!.click();
        await fixture.whenStable();
      };
      return { api, fixture, el, click };
    }

    it('sends a month to one set recipient or to another address', async () => {
      const { api, fixture, el, click } = await open(REPORTS.runs);
      Element.prototype.scrollIntoView ??= () => undefined;
      await click('listopad 2026');
      await click('Odeslat e-mailem');
      await click('Odeslat', el.querySelectorAll('.send li')[1]);
      expect(api.sendReport).toHaveBeenLastCalledWith('2026-11', [rodina]);

      await click('Odeslat e-mailem');
      const input = el.querySelector<HTMLInputElement>('.send input')!;
      input.value = 'new@example.com';
      input.dispatchEvent(new Event('input'));
      await fixture.whenStable();
      await click('Odeslat', el.querySelector('.send form')!);
      expect(api.sendReport).toHaveBeenLastCalledWith('2026-11', [{ address: 'new@example.com', template: 'energy-report-cs.html' }]);
    });

    it('offers a run that missed someone to be sent again, to them only', async () => {
      const { api, el, click } = await open([run(2, { emailsSent: 1, delivered: [rodina], undelivered: [pavel] })]);
      expect(el.querySelector('.run .chip')!.textContent).toBe('odesláno 1 z 2');
      await click('Odeslat znovu');
      expect(api.sendReport).not.toHaveBeenCalled();
      await click('Odeslat', el.querySelector('.run .confirm')!);
      expect(api.sendReport).toHaveBeenCalledWith('2026-11', [pavel]);
    });

    it('offers nothing once a later run reached them', async () => {
      const { el } = await open([
        run(3, { trigger: 'SEND', emailsSent: 1, delivered: [pavel] }),
        run(2, { emailsSent: 1, delivered: [rodina], undelivered: [pavel] }),
      ]);
      expect(el.querySelectorAll('.run button').length).toBe(0);
    });

    it('makes the whole report again when it failed before the mailing', async () => {
      const { api, el, click } = await open([run(2, { status: 'FAILED', step: 'METER', emailsSent: 0 })]);
      await click('Zpracovat a odeslat znovu');
      await click('Odeslat', el.querySelector('.run .confirm')!);
      expect(api.runReport).toHaveBeenCalledWith('2026-11', true);
    });
  });
});
