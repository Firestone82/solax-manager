import { Component, computed, inject, OnDestroy, OnInit, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { BarCategory, BarChart, BarSeries } from '../../components/bar-chart/bar-chart';
import { Legend } from '../../components/legend/legend';
import { ApiService } from '../../core/api.service';
import { DashboardStore } from '../../core/dashboard.store';
import { dayLabel, kwh, money, monthLabel, num1, percent, shortDay, stamp } from '../../core/format';
import { hiddenSeries, LegendItem } from '../../core/legend';
import { ReportDetail, ReportMonth, ReportRun, Reports, ReportStep, SummaryRow } from '../../core/models';

/** A row of the report as the page shows it: the sums the files leave to the reader. */
export interface Totals {
  yield: number;
  consumption: number;
  importGrid: number;
  importSelf: number;
  import: number;
  exportGrid: number;
  exportSelf: number;
  export: number;
  cost: number;
  revenue: number;
  savings: number;
  balance: number;
  selfUse: number;
}

export function totals(r: SummaryRow): Totals {
  const cost = r.importCostGrid + r.importCostSelf;
  const revenue = r.exportRevenueGrid + r.exportRevenueSelf;
  return {
    yield: r.yield,
    consumption: r.consumption,
    importGrid: r.importGrid,
    importSelf: r.importSelf,
    import: r.importGrid + r.importSelf,
    exportGrid: r.exportGrid,
    exportSelf: r.exportSelf,
    export: r.exportGrid + r.exportSelf,
    cost,
    revenue,
    savings: r.savings,
    balance: revenue - cost + r.savings,
    selfUse: r.selfUsePercentage,
  };
}

/** Lower case without diacritics, so "cerven" finds "červen". */
export function plain(text: string): string {
  return text.normalize('NFD').replace(/\p{Diacritic}/gu, '').toLowerCase();
}

type SortKey = 'month' | keyof Totals;

const STEP_LABELS: Record<ReportStep, string> = {
  METER: 'ČEZ – data elektroměru',
  INVERTER: 'SolaX – historie střídače',
  PRICES: 'Spotové ceny',
  CALCULATION: 'Výpočet',
  EXPORT: 'Uložení souborů',
  MAIL: 'Odeslání e-mailu',
};

const TRIGGER_LABELS: Record<ReportRun['trigger'], string> = {
  SCHEDULE: 'plán',
  CATCH_UP: 'dohnání po restartu',
  MANUAL: 'ručně',
};

const MONTH_SERIES = [
  { key: 'yield', label: 'výroba', color: 'var(--sun)' },
  { key: 'consumption', label: 'spotřeba', color: 'var(--ink-soft)' },
  { key: 'import', label: 'odběr', color: 'var(--danger)' },
  { key: 'export', label: 'dodávka', color: 'var(--accent)' },
] as const;

/**
 * The monthly reports exported to the report directory: every month with its totals, searchable
 * and sortable, a month's days and best export days, its Excel file, and making it again.
 */
@Component({
  selector: 'app-reports-page',
  imports: [BarChart, Legend],
  templateUrl: './reports.page.html',
  styleUrl: './reports.page.scss',
})
export class ReportsPage implements OnInit, OnDestroy {
  private readonly api = inject(ApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  protected readonly store = inject(DashboardStore);

  protected readonly data = signal<Reports | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly notice = signal<string | null>(null);

  protected readonly query = signal('');
  protected readonly year = signal<number | null>(null);
  protected readonly sort = signal<{ key: SortKey; desc: boolean }>({ key: 'month', desc: true });

  protected readonly selected = signal<string | null>(null);
  protected readonly detail = signal<ReportDetail | null>(null);
  protected readonly detailLoading = signal(false);
  protected readonly dayQuery = signal('');
  /** The email action waiting for confirmation. */
  protected readonly confirming = signal(false);
  protected readonly starting = signal(false);
  protected readonly otherMonth = signal(previousMonth());

  protected readonly monthsHidden = hiddenSeries('reports.months');
  protected readonly daysHidden = hiddenSeries('reports.days');

  protected readonly fmt = { kwh, money, percent, monthLabel, shortDay, dayLabel, stamp, num1 };
  protected readonly steps = STEP_LABELS;
  protected readonly triggers = TRIGGER_LABELS;
  protected readonly maxMonth = previousMonth();

  private timer: ReturnType<typeof setInterval> | null = null;
  private wasRunning = false;

  ngOnInit(): void {
    const month = this.route.snapshot.queryParamMap.get('mesic');
    if (month) void this.select(month, false);
    void this.load();
    this.timer = setInterval(() => void this.load(), 60_000);
  }

  ngOnDestroy(): void {
    if (this.timer) clearInterval(this.timer);
  }

  private async load(): Promise<void> {
    try {
      const data = await this.api.reports();
      this.data.set(data);
      this.error.set(null);
      const running = !!data.running;
      if (this.wasRunning && !running) {
        const last = data.runs[0];
        if (last?.status === 'OK') this.notice.set(`Report za ${monthLabel(last.month)} je hotový.`);
        if (last && this.selected() === last.month) void this.loadDetail(last.month);
      }
      this.wasRunning = running;
      // while a report is being made, look every few seconds
      if (running) setTimeout(() => void this.load(), 3000);
    } catch (e) {
      this.error.set((e as Error).message);
    }
  }

  // ------------------------------------------------------------ the list of months

  protected readonly years = computed(() =>
    [...new Set((this.data()?.months ?? []).map((m) => Number(m.month.slice(0, 4))))].sort((a, b) => b - a),
  );

  protected readonly rows = computed(() => {
    const q = plain(this.query().trim());
    const year = this.year();
    const { key, desc } = this.sort();
    const list = (this.data()?.months ?? [])
      .filter((m) => year == null || m.month.startsWith(String(year)))
      .filter((m) => !q || this.searchText(m).includes(q))
      .map((m) => ({ month: m.month, excel: m.excel, label: monthLabel(m.month), t: totals(m.total) }));
    const value = (r: (typeof list)[number]) => (key === 'month' ? r.month : r.t[key]);
    return list.sort((a, b) => {
      const va = value(a);
      const vb = value(b);
      const order = va < vb ? -1 : va > vb ? 1 : 0;
      return desc ? -order : order;
    });
  });

  /** Sums of the months shown. */
  protected readonly sum = computed(() => {
    const rows = this.rows();
    if (rows.length < 2) return null;
    const add = (k: keyof Totals) => rows.reduce((s, r) => s + r.t[k], 0);
    return {
      yield: add('yield'), consumption: add('consumption'), import: add('import'), export: add('export'),
      cost: add('cost'), revenue: add('revenue'), savings: add('savings'), balance: add('balance'),
    };
  });

  private searchText(m: ReportMonth): string {
    const [y, mm] = m.month.split('-');
    return plain(`${monthLabel(m.month)} ${m.month} ${Number(mm)}/${y} ${Number(mm)}. ${y} ${Number(mm)}/${y.slice(2)}`);
  }

  protected setSort(key: SortKey): void {
    const current = this.sort();
    this.sort.set({ key, desc: current.key === key ? !current.desc : true });
  }

  protected sortState(key: SortKey): 'ascending' | 'descending' | 'none' {
    const s = this.sort();
    return s.key !== key ? 'none' : s.desc ? 'descending' : 'ascending';
  }

  protected readonly monthCategories = computed<BarCategory[]>(() =>
    [...this.rows()].sort((a, b) => a.month.localeCompare(b.month)).map((r) => ({
      key: r.month,
      label: `${Number(r.month.slice(5))}/${r.month.slice(2, 4)}`,
      title: r.label,
    })),
  );

  protected readonly monthSeries = computed<BarSeries[]>(() => {
    const rows = [...this.rows()].sort((a, b) => a.month.localeCompare(b.month));
    return MONTH_SERIES.map((s) => ({ key: s.key, label: s.label, color: s.color, values: rows.map((r) => r.t[s.key]) }));
  });

  protected readonly monthLegend: LegendItem[] = MONTH_SERIES.map((s) => ({ key: s.key, label: s.label, color: s.color }));
  protected readonly formatKwh = (v: number) => kwh(v);
  protected readonly tickKwh = (v: number) => (Math.abs(v) >= 1000 ? `${num1(v / 1000)} MWh` : `${Math.round(v)}`);

  // ------------------------------------------------------------ a month

  protected async select(month: string, scroll = true): Promise<void> {
    if (this.selected() === month) {
      this.selected.set(null);
      this.detail.set(null);
      void this.router.navigate([], { queryParams: { mesic: null }, replaceUrl: true });
      return;
    }
    this.selected.set(month);
    this.confirming.set(false);
    this.dayQuery.set('');
    void this.router.navigate([], { queryParams: { mesic: month }, replaceUrl: true });
    await this.loadDetail(month);
    if (scroll) document.getElementById('report-detail')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }

  private async loadDetail(month: string): Promise<void> {
    this.detailLoading.set(true);
    try {
      this.detail.set(await this.api.report(month));
    } catch (e) {
      this.detail.set(null);
      this.error.set((e as Error).message);
    } finally {
      this.detailLoading.set(false);
    }
  }

  protected readonly detailTotals = computed(() => {
    const d = this.detail();
    return d ? totals(d.total) : null;
  });

  protected readonly days = computed(() => {
    const q = plain(this.dayQuery().trim());
    return (this.detail()?.daily ?? [])
      .map((d) => ({ day: d.date.slice(0, 10), t: totals(d), price: d.exportGrid > 0 ? d.exportRevenueGrid / d.exportGrid : null }))
      .filter((d) => !q || plain(`${dayLabel(d.day)} ${shortDay(d.day)} ${d.day}`).includes(q));
  });

  protected readonly dayCategories = computed<BarCategory[]>(() =>
    (this.detail()?.daily ?? []).map((d) => ({ key: d.date, label: `${Number(d.date.slice(8, 10))}.`, title: dayLabel(d.date.slice(0, 10)) })),
  );

  protected readonly daySeries = computed<BarSeries[]>(() => {
    const days = (this.detail()?.daily ?? []).map(totals);
    return MONTH_SERIES.map((s) => ({ key: s.key, label: s.label, color: s.color, values: days.map((t) => t[s.key]) }));
  });

  protected readonly excelUrl = computed(() => {
    const month = this.selected();
    const row = this.data()?.months.find((m) => m.month === month);
    return month && row?.excel ? this.api.reportExcelUrl(month) : null;
  });

  // ------------------------------------------------------------ making a report

  protected readonly running = computed(() => this.data()?.running ?? null);
  protected readonly canRun = computed(() => this.store.controllable() && !this.running() && !this.starting());

  protected async run(month: string, email: boolean): Promise<void> {
    this.confirming.set(false);
    this.starting.set(true);
    this.notice.set(null);
    try {
      await this.api.runReport(month, email);
      this.wasRunning = true;
      await this.load();
    } catch (e) {
      this.error.set((e as Error).message);
    } finally {
      this.starting.set(false);
    }
  }

  protected runStatus(run: ReportRun): string {
    if (run.status === 'RUNNING') return 'běží';
    if (run.status === 'OK') return run.emailsSent > 0 ? `odesláno (${run.emailsSent})` : 'hotovo';
    return 'chyba';
  }
}

/** The last finished month, YYYY-MM. */
function previousMonth(): string {
  const now = new Date();
  const d = new Date(Date.UTC(now.getFullYear(), now.getMonth() - 1, 15));
  return d.toISOString().slice(0, 7);
}
