import { Component, computed, inject, OnDestroy, OnInit, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { BarCategory, BarChart, BarSeries } from '../../components/bar-chart/bar-chart';
import { ChartExpand } from '../../components/chart-expand/chart-expand';
import { ChartFrame } from '../../core/chart-frame';
import { Legend } from '../../components/legend/legend';
import { Split, SplitPart } from '../../components/split/split';
import { ApiService } from '../../core/api.service';
import { DashboardStore } from '../../core/dashboard.store';
import { ToastService } from '../../core/toast';
import { dayLabel, kwh, money, monthLabel, num1, percent, shortDay, stamp } from '../../core/format';
import { hiddenSeries, LegendItem } from '../../core/legend';
import { ReportDetail, ReportMonth, ReportRecipient, ReportRun, Reports, ReportStep, SummaryRow } from '../../core/models';

/** A row of the report as the page shows it: the sums the files leave to the reader, per supply too. */
export interface Totals {
  yield: number;
  consumption: number;
  selfConsumed: number;
  importGrid: number;
  importSelf: number;
  import: number;
  exportGrid: number;
  exportSelf: number;
  export: number;
  costGrid: number;
  costSelf: number;
  /** The part of costSelf charged for taking more from the second supply than was sent to it. */
  surcharge: number;
  cost: number;
  revenueGrid: number;
  revenueSelf: number;
  revenue: number;
  savings: number;
  balanceGrid: number;
  balanceSelf: number;
  balance: number;
  selfUse: number;
}

export function totals(r: SummaryRow, surcharge = 0): Totals {
  const costGrid = r.importCostGrid;
  const costSelf = r.importCostSelf;
  const revenueGrid = r.exportRevenueGrid;
  const revenueSelf = r.exportRevenueSelf;
  return {
    yield: r.yield,
    consumption: r.consumption,
    selfConsumed: r.selfConsummated,
    importGrid: r.importGrid,
    importSelf: r.importSelf,
    import: r.importGrid + r.importSelf,
    exportGrid: r.exportGrid,
    exportSelf: r.exportSelf,
    export: r.exportGrid + r.exportSelf,
    costGrid,
    costSelf,
    surcharge,
    cost: costGrid + costSelf,
    revenueGrid,
    revenueSelf,
    revenue: revenueGrid + revenueSelf,
    savings: r.savings,
    balanceGrid: revenueGrid - costGrid,
    balanceSelf: revenueSelf - costSelf,
    balance: revenueGrid + revenueSelf - costGrid - costSelf + r.savings,
    selfUse: r.selfUsePercentage,
  };
}

/** Adds the rows up; the self-use rate is worked out again from the sums, as the report does it. */
export function sumTotals(rows: Totals[]): Totals {
  const sum = {} as Record<keyof Totals, number>;
  for (const key of Object.keys(rows[0] ?? {}) as (keyof Totals)[]) {
    sum[key] = rows.reduce((s, r) => s + r[key], 0);
  }
  if (rows.length) sum.selfUse = sum.consumption === 0 ? 100 : Math.max((sum.selfConsumed / sum.consumption) * 100, 0);
  return sum;
}

/** "3 měsíce", "5 měsíců". */
export function monthsCount(n: number): string {
  return `${n} ${n === 1 ? 'měsíc' : n >= 2 && n <= 4 ? 'měsíce' : 'měsíců'}`;
}

/** "3 roky", "5 let". */
export function yearsCount(n: number): string {
  return `${n} ${n === 1 ? 'rok' : n >= 2 && n <= 4 ? 'roky' : 'let'}`;
}

/** One row of the table: a year or a month. */
interface PeriodRow {
  key: string;
  label: string;
  /** Set for a year with fewer than twelve months. */
  note?: string;
  excel?: boolean;
  t: Totals;
  b: Breakdown;
}

export type ReportView = 'years' | 'months';

/** What each value that two supplies add up to is made of. */
export interface Breakdown {
  import: SplitPart[];
  export: SplitPart[];
  cost: SplitPart[];
  revenue: SplitPart[];
  balance: SplitPart[];
}

export function breakdown(t: Totals): Breakdown {
  const perKwh = (money_: number, energy: number) => (energy > 0.0005 ? `${kwh(energy)} po ${money(money_ / energy)}/kWh` : undefined);
  return {
    import: [
      { label: 'měřená síť', value: t.importGrid },
      { label: 'druhá přípojka', value: t.importSelf },
    ],
    export: [
      { label: 'měřená síť', value: t.exportGrid },
      { label: 'druhá přípojka', value: t.exportSelf },
    ],
    cost: [
      { label: 'měřená síť', value: t.costGrid, note: perKwh(t.costGrid, t.importGrid) },
      {
        label: 'druhá přípojka',
        value: t.costSelf,
        note: t.surcharge > 0
          ? `${kwh(t.importSelf)} za denní a noční cenu, z toho ${money(t.surcharge)} příplatek za odběr nad dodávku`
          : t.importSelf > 0.0005 ? `${kwh(t.importSelf)} za denní a noční cenu` : undefined,
      },
    ],
    revenue: [
      { label: 'měřená síť', value: t.revenueGrid, note: t.exportGrid > 0.0005 ? `${perKwh(t.revenueGrid, t.exportGrid)} – spotová cena po odečtení poplatku` : undefined },
      { label: 'druhá přípojka', value: t.revenueSelf },
    ],
    balance: [
      { label: 'měřená síť', value: t.balanceGrid, note: `výnos ${money(t.revenueGrid)} − náklady ${money(t.costGrid)}` },
      { label: 'druhá přípojka', value: t.balanceSelf, note: `výnos ${money(t.revenueSelf)} − náklady ${money(t.costSelf)}` },
      { label: 'úspora vlastní výrobou', value: t.savings, note: `${kwh(t.selfConsumed)} spotřebovaných z vlastní výroby místo nákupu ze sítě` },
    ],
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
  SEND: 'jen odeslání',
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
  imports: [BarChart, ChartExpand, ChartFrame, Legend, Split],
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
  private readonly toast = inject(ToastService);

  protected readonly query = signal('');
  protected readonly currentYear = new Date().getFullYear();
  /** The year the months are shown for, {@code null} for all of them; the current one by default. */
  protected readonly year = signal<number | null>(this.currentYear);
  /** The table by years, or by months (of the chosen year); a month opens its days. */
  protected readonly view = signal<ReportView>('months');
  protected readonly sort = signal<{ key: SortKey; desc: boolean }>({ key: 'month', desc: true });

  protected readonly selected = signal<string | null>(null);
  protected readonly detail = signal<ReportDetail | null>(null);
  protected readonly detailLoading = signal(false);
  protected readonly dayQuery = signal('');
  /** The choice of who to mail the month's report to. */
  protected readonly sending = signal(false);
  protected readonly customAddress = signal('');
  protected readonly customTemplate = signal('energy-report-cs.html');
  /** The run whose repeat waits for confirmation. */
  protected readonly confirmingRun = signal<number | null>(null);
  protected readonly starting = signal(false);
  protected readonly otherMonth = signal(previousMonth());

  protected readonly monthsHidden = hiddenSeries('reports.months');
  protected readonly daysHidden = hiddenSeries('reports.days');

  protected readonly fmt = { yearsCount, kwh, money, percent, monthLabel, shortDay, dayLabel, stamp, num1 };
  protected readonly steps = STEP_LABELS;
  protected readonly triggers = TRIGGER_LABELS;
  protected readonly maxMonth = previousMonth();

  private timer: ReturnType<typeof setInterval> | null = null;
  private wasRunning = false;

  ngOnInit(): void {
    const params = this.route.snapshot.queryParamMap;
    if (params.get('pohled') === 'roky') this.view.set('years');
    const year = params.get('rok');
    if (year === 'vse') this.year.set(null);
    else if (Number(year)) this.year.set(Number(year));
    const month = params.get('mesic');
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
        if (last) this.announce(last);
        if (last && this.selected() === last.month) void this.loadDetail(last.month);
      }
      this.wasRunning = running;
      // while a report is being made, look every few seconds
      if (running) setTimeout(() => void this.load(), 3000);
    } catch (e) {
      this.error.set((e as Error).message);
    }
  }

  private announce(run: ReportRun): void {
    const report = `Report za ${monthLabel(run.month)}`;
    const sendOnly = run.trigger === 'SEND';
    if (run.status === 'FAILED') {
      this.toast.error(`${report} se nepodařil${sendOnly ? 'o odeslat' : ''}`, run.message ?? 'Podrobnosti jsou v posledních bězích.');
    } else if (run.undelivered.length) {
      this.toast.warning(`${report} nedostali všichni`, run.message ?? undefined);
    } else {
      this.toast.success(`${report} je ${sendOnly ? 'odeslaný' : 'hotový'}`, run.message ?? undefined);
    }
  }

  // ------------------------------------------------------------ the list of months

  /** The current year and the three before it - always offered, with reports or without. */
  protected readonly recentYears = [0, 1, 2, 3].map((back) => this.currentYear - back);

  /** Years further back that have reports, offered in a select. */
  protected readonly olderYears = computed(() =>
    [...new Set((this.data()?.months ?? []).map((m) => Number(m.month.slice(0, 4))))]
      .filter((y) => y < this.currentYear - 3)
      .sort((a, b) => b - a),
  );

  protected readonly rows = computed(() => {
    const q = plain(this.query().trim());
    const year = this.year();
    const { key, desc } = this.sort();
    const list = (this.data()?.months ?? [])
      .filter((m) => year == null || m.month.startsWith(String(year)))
      .filter((m) => !q || this.searchText(m).includes(q))
      .map((m): PeriodRow => {
        const t = totals(m.total, m.surcharge);
        return { key: m.month, excel: m.excel, label: monthLabel(m.month), t, b: breakdown(t) };
      });
    return sortRows(list, key, desc);
  });

  /** Every year with the sums of its months. */
  protected readonly yearRows = computed(() => {
    const q = plain(this.query().trim());
    const { key, desc } = this.sort();
    const byYear = new Map<string, ReportMonth[]>();
    for (const m of this.data()?.months ?? []) {
      const y = m.month.slice(0, 4);
      byYear.set(y, [...(byYear.get(y) ?? []), m]);
    }
    const list = [...byYear].filter(([y]) => !q || y.includes(q)).map(([y, months]): PeriodRow => {
      const t = sumTotals(months.map((m) => totals(m.total, m.surcharge)));
      return { key: y, label: y, note: months.length < 12 ? monthsCount(months.length) : undefined, t, b: breakdown(t) };
    });
    return sortRows(list, key, desc);
  });

  protected readonly tableRows = computed(() => (this.view() === 'years' ? this.yearRows() : this.rows()));

  /** Sums of the rows shown. */
  protected readonly sum = computed(() => {
    const rows = this.tableRows();
    if (rows.length < 2) return null;
    const t = sumTotals(rows.map((r) => r.t));
    return { t, b: breakdown(t) };
  });

  protected setView(view: ReportView): void {
    this.view.set(view);
    this.query.set('');
    this.updateUrl();
  }

  protected setYear(year: number | null): void {
    this.year.set(year);
    this.updateUrl();
  }

  /** From the years down to the months of one of them. */
  protected openYear(year: string): void {
    this.year.set(Number(year));
    this.setView('months');
  }

  protected open(row: PeriodRow): void {
    if (this.view() === 'years') this.openYear(row.key);
    else void this.select(row.key);
  }

  private yearParam(): string | null {
    const year = this.year();
    return year === null ? 'vse' : year === this.currentYear ? null : String(year);
  }

  private updateUrl(): void {
    void this.router.navigate([], {
      queryParams: { pohled: this.view() === 'years' ? 'roky' : null, rok: this.view() === 'months' ? this.yearParam() : null },
      queryParamsHandling: 'merge',
      replaceUrl: true,
    });
  }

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

  private readonly chartRows = computed(() => [...this.tableRows()].sort((a, b) => a.key.localeCompare(b.key)));

  protected readonly monthCategories = computed<BarCategory[]>(() =>
    this.chartRows().map((r) => ({
      key: r.key,
      label: r.key.length === 4 ? r.key : `${Number(r.key.slice(5))}/${r.key.slice(2, 4)}`,
      title: r.note ? `${r.label} (${r.note})` : r.label,
    })),
  );

  protected readonly monthSeries = computed<BarSeries[]>(() =>
    MONTH_SERIES.map((s) => ({ key: s.key, label: s.label, color: s.color, values: this.chartRows().map((r) => r.t[s.key]) })),
  );

  protected readonly monthLegend: LegendItem[] = MONTH_SERIES.map((s) => ({ key: s.key, label: s.label, color: s.color }));
  protected readonly formatKwh = (v: number) => kwh(v);
  protected readonly tickKwh = (v: number) => (Math.abs(v) >= 1000 ? `${num1(v / 1000)} MWh` : `${Math.round(v)}`);

  // ------------------------------------------------------------ a month

  protected async select(month: string, scroll = true): Promise<void> {
    if (this.selected() === month) {
      this.selected.set(null);
      this.detail.set(null);
      void this.router.navigate([], { queryParams: { mesic: null }, queryParamsHandling: 'merge', replaceUrl: true });
      return;
    }
    this.selected.set(month);
    this.sending.set(false);
    this.dayQuery.set('');
    void this.router.navigate([], { queryParams: { mesic: month }, queryParamsHandling: 'merge', replaceUrl: true });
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
    if (!d) return null;
    const t = totals(d.total, d.surcharge);
    return { ...t, b: breakdown(t) };
  });

  protected readonly days = computed(() => {
    const q = plain(this.dayQuery().trim());
    return (this.detail()?.daily ?? [])
      .map((d) => {
        const t = totals(d);
        return { day: d.date.slice(0, 10), t, b: breakdown(t) };
      })
      .filter((d) => !q || plain(`${dayLabel(d.day)} ${shortDay(d.day)} ${d.day}`).includes(q));
  });

  protected readonly dayCategories = computed<BarCategory[]>(() =>
    (this.detail()?.daily ?? []).map((d) => ({ key: d.date, label: `${Number(d.date.slice(8, 10))}.`, title: dayLabel(d.date.slice(0, 10)) })),
  );

  protected readonly daySeries = computed<BarSeries[]>(() => {
    const days = (this.detail()?.daily ?? []).map((d) => totals(d));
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

  /** Mails the report as it was made, without downloading anything. */
  protected async send(month: string, recipients: ReportRecipient[]): Promise<void> {
    this.confirmingRun.set(null);
    this.starting.set(true);
    try {
      await this.api.sendReport(month, recipients);
      this.sending.set(false);
      this.customAddress.set('');
      this.toast.info(`Odesílám report za ${monthLabel(month)}`, recipients.map((r) => r.address).join(', '));
      this.wasRunning = true;
      await this.load();
    } catch (e) {
      this.toast.error('Report se nepodařilo odeslat', (e as Error).message);
    } finally {
      this.starting.set(false);
    }
  }

  /**
   * What can be repeated of each run that failed: mailing the addresses still without the
   * report, or the whole report when it never got to the mailing. Later runs that made up for
   * it are taken into account.
   */
  protected readonly repeats = computed(() => {
    const runs = this.data()?.runs ?? [];
    const repeats = new Map<number, { recipients: ReportRecipient[] }>();
    runs.forEach((run, i) => {
      const later = runs.slice(0, i).filter((r) => r.month === run.month);
      if (run.undelivered.length) {
        const reached = new Set(later.flatMap((r) => r.delivered.map((d) => d.address.toLowerCase())));
        const recipients = run.undelivered.filter((r) => !reached.has(r.address.toLowerCase()));
        if (recipients.length) repeats.set(run.id, { recipients });
      } else if (run.status === 'FAILED' && run.email && run.trigger !== 'SEND' && !later.some((r) => r.status === 'OK' && r.emailsSent > 0)) {
        repeats.set(run.id, { recipients: [] });
      }
    });
    return repeats;
  });

  protected repeat(run: ReportRun, recipients: ReportRecipient[]): void {
    void (recipients.length ? this.send(run.month, recipients) : this.run(run.month, true));
  }

  protected addresses(recipients: ReportRecipient[]): string {
    return recipients.map((r) => r.address).join(', ');
  }

  protected async run(month: string, email: boolean): Promise<void> {
    this.confirmingRun.set(null);
    this.starting.set(true);
    try {
      await this.api.runReport(month, email);
      this.toast.info(`Zpracovávám report za ${monthLabel(month)}`,
        `Stahují se data z portálů, může to trvat několik minut${email ? '; pak se report pošle e-mailem' : ''}.`);
      this.wasRunning = true;
      await this.load();
    } catch (e) {
      this.toast.error('Report se nepodařilo spustit', (e as Error).message);
    } finally {
      this.starting.set(false);
    }
  }

  protected runStatus(run: ReportRun): string {
    if (run.status === 'RUNNING') return 'běží';
    if (run.status === 'OK' && run.undelivered.length) return `odesláno ${run.emailsSent} z ${run.emailsSent + run.undelivered.length}`;
    if (run.status === 'OK') return run.emailsSent > 0 ? `odesláno (${run.emailsSent})` : 'hotovo';
    return 'chyba';
  }
}

function sortRows(list: PeriodRow[], key: SortKey, desc: boolean): PeriodRow[] {
  const value = (r: PeriodRow) => (key === 'month' ? r.key : r.t[key]);
  return list.sort((a, b) => {
    const va = value(a);
    const vb = value(b);
    const order = va < vb ? -1 : va > vb ? 1 : 0;
    return desc ? -order : order;
  });
}

/** The last finished month, YYYY-MM. */
function previousMonth(): string {
  const now = new Date();
  const d = new Date(Date.UTC(now.getFullYear(), now.getMonth() - 1, 15));
  return d.toISOString().slice(0, 7);
}
