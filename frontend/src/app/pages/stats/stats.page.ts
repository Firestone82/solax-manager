import { Component, computed, effect, inject, OnDestroy, OnInit, signal, untracked } from '@angular/core';
import { BarCategory, BarChart, BarSeries } from '../../components/bar-chart/bar-chart';
import { DayPicker } from '../../components/day-picker/day-picker';
import { ChartExpand } from '../../components/chart-expand/chart-expand';
import { ChartFrame } from '../../core/chart-frame';
import { Legend } from '../../components/legend/legend';
import { ChartBand, LineChart, LineSeries } from '../../components/line-chart/line-chart';
import { anomalyKey } from '../../core/anomalies';
import { ApiService } from '../../core/api.service';
import { DashboardStore, remember, stored } from '../../core/dashboard.store';
import { addDays, dayLabel, getZone, kwh, money, num1, origin, percent, power, shortDay, stamp, time, today } from '../../core/format';
import { hiddenSeries, LegendItem } from '../../core/legend';
import { ActionFailure, Anomaly, BatteryDay, DailyStats, StatsDay } from '../../core/models';
import { zonedToIso } from '../../core/zoned';
import { curvePoints } from './curve';
import { summarize } from './stats-summary';

const ENERGY: { key: keyof DailyStats; label: string; color: string }[] = [
  { key: 'yieldKwh', label: 'vyrobeno', color: 'var(--sun)' },
  { key: 'exportKwh', label: 'do sítě', color: 'var(--accent)' },
  { key: 'importKwh', label: 'ze sítě', color: 'var(--danger)' },
  { key: 'chargedKwh', label: 'do baterie', color: 'var(--success)' },
  { key: 'dischargedKwh', label: 'z baterie', color: 'var(--battery-out)' },
];

const MONEY: { key: keyof DailyStats; label: string; color: string }[] = [
  { key: 'exportRevenue', label: 'výnos z dodávky', color: 'var(--success)' },
  { key: 'soldRevenue', label: 'z toho prodej baterie', color: 'var(--sell)' },
  { key: 'importCost', label: 'nákup ze sítě', color: 'var(--danger)' },
];

type AlertRow =
  | { key: string; at: number; anomaly: Anomaly; failure?: never }
  | { key: string; at: number; failure: ActionFailure; anomaly?: never };

/** Daily energies, money and battery over a period, and the course of any day. */
@Component({
  selector: 'app-stats-page',
  imports: [BarChart, ChartExpand, ChartFrame, LineChart, Legend, DayPicker],
  templateUrl: './stats.page.html',
  styleUrl: './stats.page.scss',
})
export class StatsPage implements OnInit, OnDestroy {
  private readonly api = inject(ApiService);
  protected readonly store = inject(DashboardStore);

  protected readonly ranges = [7, 30, 90, 365];
  protected readonly range = signal(30);
  protected readonly days = signal<DailyStats[]>([]);
  private readonly anomalies = signal<Anomaly[]>([]);
  private readonly failures = signal<ActionFailure[]>([]);
  protected readonly batteryDays = signal<BatteryDay[]>([]);
  protected readonly batteryCapacity = signal(0);
  protected readonly checksEnabled = signal(false);
  protected readonly alertPreview = 3;
  protected readonly alertLimit = signal(this.alertPreview);
  /** The anomaly picked in the list, highlighted in the course of its day. */
  protected readonly picked = signal<string | null>(null);
  protected readonly anomalyKey = anomalyKey;
  protected readonly error = signal<string | null>(null);
  protected readonly loaded = signal(false);
  private rangeRequest = 0;
  private curveRequest = 0;

  protected readonly curveDay = signal(today());
  /** Averaging of the day's course, minutes (1 = every sample). */
  protected readonly curveSteps = [1, 5, 15];
  protected readonly curveStep = signal(Number(stored('stats.curveStep', '15')) || 15);
  private readonly curveData = signal<StatsDay | null>(null);
  protected readonly samplesLoading = signal(true);
  protected readonly curveError = signal<string | null>(null);

  protected readonly energyHidden = hiddenSeries('stats.energy');
  protected readonly moneyHidden = hiddenSeries('stats.money');
  protected readonly batteryHidden = hiddenSeries('stats.battery');
  protected readonly curveHidden = hiddenSeries('stats.curve');

  protected readonly fmt = { kwh, money, num1, origin, percent, shortDay, stamp };
  protected readonly today = today;

  /** While the page is open, what the tab counts as new has been seen. */
  private readonly seeAnomalies = effect(() => {
    this.store.overview();
    untracked(() => this.store.markAnomaliesSeen());
  });

  private timer: ReturnType<typeof setInterval> | null = null;
  /** The day that was "today" at the last refresh, to follow midnight. */
  private lastToday = today();

  ngOnInit(): void {
    this.load();
    this.loadCurve();
    // new samples come every minute, the day's totals with them
    this.timer = setInterval(() => void this.refresh(), 60_000);
  }

  ngOnDestroy(): void {
    if (this.timer) clearInterval(this.timer);
  }

  private async refresh(): Promise<void> {
    const now = today();
    const newDay = now !== this.lastToday && this.curveDay() === this.lastToday;
    this.lastToday = now;
    await Promise.all([this.load(), newDay ? this.setCurveDay(now) : this.loadCurve(true)]);
  }

  protected async setRange(days: number): Promise<void> {
    this.range.set(days);
    this.alertLimit.set(this.alertPreview);
    this.error.set(null);
    this.loaded.set(false);
    await this.load();
  }

  protected async setCurveDay(day: string): Promise<void> {
    const selected = day > today() ? today() : day;
    if (selected === this.curveDay() && !this.curveError()) return;
    this.curveDay.set(selected);
    this.picked.set(null);
    this.curveData.set(null);
    this.curveError.set(null);
    await this.loadCurve();
  }

  private async load(): Promise<void> {
    const request = ++this.rangeRequest;
    try {
      const end = today();
      const stats = await this.api.dailyStats(addDays(end, 1 - this.range()), end);
      if (request !== this.rangeRequest) return;
      this.days.set(stats.days);
      this.anomalies.set(stats.anomalies);
      this.failures.set(stats.failures);
      this.batteryDays.set(stats.battery);
      this.batteryCapacity.set(stats.batteryCapacity);
      this.checksEnabled.set(stats.checksEnabled);
      this.error.set(null);
    } catch (e) {
      if (request === this.rangeRequest) this.error.set((e as Error).message);
    } finally {
      if (request === this.rangeRequest) this.loaded.set(true);
    }
  }

  /** `quiet` keeps the chart on screen while it reloads, instead of the skeleton. */
  private async loadCurve(quiet = false): Promise<void> {
    const request = ++this.curveRequest;
    if (!quiet) this.samplesLoading.set(true);
    try {
      const data = await this.api.statsDay(this.curveDay());
      if (request !== this.curveRequest) return;
      this.curveData.set(data);
      this.curveError.set(null);
    } catch (e) {
      if (request === this.curveRequest) this.curveError.set((e as Error).message);
    } finally {
      if (request === this.curveRequest) this.samplesLoading.set(false);
    }
  }

  protected readonly totals = computed(() => summarize(this.days()));

  /** Every day of the range, empty ones included, so the axis does not jump around. */
  private readonly series = computed(() => {
    const byDay = new Map(this.days().map((s) => [s.day, s]));
    const list: DailyStats[] = [];
    const end = today();
    for (let i = this.range() - 1; i >= 0; i--) {
      const day = addDays(end, -i);
      list.push(byDay.get(day) ?? emptyDay(day));
    }
    return list;
  });

  protected readonly categories = computed<BarCategory[]>(() =>
    this.series().map((s) => ({ key: s.day, label: shortDay(s.day), title: dayLabel(s.day) })),
  );

  protected readonly energySeries = computed<BarSeries[]>(() =>
    ENERGY.map((e) => ({ key: e.key, label: e.label, color: e.color, values: this.series().map((s) => s[e.key] as number) })),
  );
  protected readonly energyLegend: LegendItem[] = ENERGY.map((e) => ({ key: e.key, label: e.label, color: e.color }));

  protected readonly moneySeries = computed<BarSeries[]>(() =>
    MONEY.map((m) => ({ key: m.key, label: m.label, color: m.color, values: this.series().map((s) => s[m.key] as number) })),
  );
  protected readonly moneyLegend: LegendItem[] = MONEY.map((m) => ({ key: m.key, label: m.label, color: m.color }));

  protected readonly batterySeries = computed<BarSeries[]>(() => [
    { key: 'maxSoc', label: 'nejvýš', color: 'var(--success)', values: this.series().map((s) => s.maxSoc) },
    { key: 'minSoc', label: 'nejníž', color: 'var(--warning)', values: this.series().map((s) => s.minSoc) },
  ]);
  protected readonly batteryLegend: LegendItem[] = [
    { key: 'maxSoc', label: 'nejvyšší nabití', color: 'var(--success)' },
    { key: 'minSoc', label: 'nejnižší nabití', color: 'var(--warning)' },
  ];

  protected readonly alerts = computed(() => {
    const rows: AlertRow[] = [
      ...this.anomalies().map((anomaly) => ({ anomaly, key: anomalyKey(anomaly), at: Date.parse(anomaly.start) })),
      ...this.failures().map((failure) => ({ failure, key: `failure:${failure.id}`, at: Date.parse(failure.latest) })),
    ];
    return rows.sort((a, b) => b.at - a.at);
  });

  protected readonly visibleAlerts = computed(() => this.alerts().slice(0, this.alertLimit()));

  /** "03:18–03:38", or one time for something that took a moment. */
  protected span(a: Anomaly): string {
    const from = time(a.start);
    const to = time(a.end);
    return from === to ? from : `${from}–${to}`;
  }

  /** Shows the day of an anomaly in the course of a day, its time highlighted. */
  protected async showAnomaly(a: Anomaly): Promise<void> {
    const loading = this.setCurveDay(a.day);
    this.picked.set(anomalyKey(a));
    document.getElementById('stats-curve')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
    await loading;
  }

  protected readonly curveAnomalies = computed(() => this.curveData()?.anomalies ?? []);

  protected readonly curveBands = computed<ChartBand[]>(() =>
    this.curveAnomalies().map((a) => ({
      key: anomalyKey(a),
      from: Date.parse(a.start),
      to: Date.parse(a.end),
      tone: a.severity === 'WARNING' ? 'warning' : 'notice',
      active: anomalyKey(a) === this.picked(),
      label: `${this.span(a)} ${a.title}`,
    })),
  );

  protected readonly capacitySeries = computed<BarSeries[]>(() => {
    const byDay = new Map(this.batteryDays().map((b) => [b.day, b]));
    const values = (key: 'chargeCapacity' | 'dischargeCapacity') => this.series().map((s) => byDay.get(s.day)?.[key] ?? null);
    return [
      { key: 'charge', label: 'při nabíjení', color: 'var(--success)', values: values('chargeCapacity') },
      { key: 'discharge', label: 'při vybíjení', color: 'var(--battery-out)', values: values('dischargeCapacity') },
    ];
  });
  protected readonly capacityLegend: LegendItem[] = [
    { key: 'charge', label: 'podle nabíjení', color: 'var(--success)' },
    { key: 'discharge', label: 'podle vybíjení', color: 'var(--battery-out)' },
  ];
  protected readonly capacityHidden = hiddenSeries('stats.capacity');

  protected readonly formatKwh = (v: number) => `${num1(v)} kWh`;
  protected readonly formatMoney = (v: number) => money(v);
  protected readonly formatPercent = (v: number) => `${Math.round(v)} %`;
  protected readonly tickKwh = (v: number) => (Number.isInteger(v) ? v.toFixed(0) : num1(v));
  protected readonly tickMoney = (v: number) => v.toFixed(0);

  // ---------------------------------------------------------------- the course of a day

  protected readonly curveRange = computed(() => ({
    from: Date.parse(zonedToIso(this.curveDay(), '00:00', getZone())),
    to: Date.parse(zonedToIso(addDays(this.curveDay(), 1), '00:00', getZone())),
  }));

  protected setCurveStep(minutes: number): void {
    this.curveStep.set(minutes);
    remember('stats.curveStep', String(minutes));
  }

  private readonly points = computed(() => curvePoints(this.curveData()?.samples ?? [], this.curveStep()));
  protected readonly curveTimes = computed(() => this.points().map((p) => p.ts));
  protected readonly curveTitles = computed(() => this.points().map((p) => p.title));

  protected readonly curveSeries = computed<LineSeries[]>(() => {
    const p = this.points();
    return [
      { key: 'pv', label: 'výroba', color: 'var(--sun)', values: p.map((x) => x.pv), area: true },
      { key: 'load', label: 'spotřeba', color: 'var(--ink-soft)', values: p.map((x) => x.load) },
      { key: 'export', label: 'do sítě', color: 'var(--accent)', values: p.map((x) => x.export) },
      { key: 'import', label: 'ze sítě', color: 'var(--danger)', values: p.map((x) => x.import) },
      { key: 'soc', label: 'nabití baterie', color: 'var(--success)', values: p.map((x) => x.soc), axis: 'right', dashed: true },
    ];
  });
  protected readonly curveLegend: LegendItem[] = [
    { key: 'pv', label: 'výroba', color: 'var(--sun)' },
    { key: 'load', label: 'spotřeba', color: 'var(--ink-soft)', swatch: 'line' },
    { key: 'export', label: 'do sítě', color: 'var(--accent)', swatch: 'line' },
    { key: 'import', label: 'ze sítě', color: 'var(--danger)', swatch: 'line' },
    { key: 'soc', label: 'nabití baterie (pravá osa)', color: 'var(--success)', swatch: 'dash' },
  ];
  protected readonly formatCurve = (v: number, s: LineSeries) => (s.axis === 'right' ? `${Math.round(v)} %` : power(v));
  protected readonly tickPower = (v: number) =>
    v === 0 ? '0' : Math.abs(v) >= 1000 ? `${(v / 1000).toLocaleString('cs-CZ', { maximumFractionDigits: 1 })} kW` : `${Math.round(v)} W`;

  protected readonly curveTitle = computed(() => {
    const day = this.curveDay();
    return day === today() ? 'Průběh dne – dnes' : `Průběh dne – ${dayLabel(day)}`;
  });
}

function emptyDay(day: string): DailyStats {
  return {
    day, yieldKwh: 0, exportKwh: 0, importKwh: 0, chargedKwh: 0, dischargedKwh: 0, exportMeteredKwh: 0,
    exportSecondKwh: 0, exportRevenue: 0, importCost: 0, soldKwh: 0, soldRevenue: 0, minSoc: null, maxSoc: null,
  };
}
