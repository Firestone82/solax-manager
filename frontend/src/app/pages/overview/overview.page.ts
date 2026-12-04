import { Component, computed, inject, signal } from '@angular/core';
import { Activity } from '../../components/activity/activity';
import { ChargingCard } from '../../components/charging-card/charging-card';
import { DayPicker } from '../../components/day-picker/day-picker';
import { Legend } from '../../components/legend/legend';
import { EnergyFlow } from '../../components/energy-flow/energy-flow';
import { MODE_COLOR, ModeChart, PlannedSegment } from '../../components/mode-chart/mode-chart';
import { PLAN_LANES, PlanChart } from '../../components/plan-chart/plan-chart';
import { PriceChart } from '../../components/price-chart/price-chart';
import { QuickActions } from '../../components/quick-actions/quick-actions';
import { SellingCard } from '../../components/selling-card/selling-card';
import { StatTiles } from '../../components/stat-tiles/stat-tiles';
import { WeatherChart } from '../../components/weather-chart/weather-chart';
import { DashboardStore, remember, stored } from '../../core/dashboard.store';
import { addDays, dayLabel, getZone, MODE_LABELS, num2, price, shortDay, time } from '../../core/format';
import { zonedToIso } from '../../core/zoned';
import { hiddenSeries, LegendItem } from '../../core/legend';

@Component({
  selector: 'app-overview-page',
  imports: [DayPicker, Legend, StatTiles, EnergyFlow, PriceChart, WeatherChart, ModeChart, SellingCard, ChargingCard, QuickActions,
    PlanChart, Activity],
  templateUrl: './overview.page.html',
  styleUrl: './overview.page.scss',
})
export class OverviewPage {
  protected readonly store = inject(DashboardStore);
  protected readonly o = computed(() => this.store.overview());

  /** Series switched off in each chart's legend, remembered in the browser. */
  protected readonly priceHidden = hiddenSeries('price');
  protected readonly weatherHidden = hiddenSeries('weather');
  protected readonly modeHidden = hiddenSeries('mode');
  protected readonly planHidden = hiddenSeries('plan');

  protected readonly priceLegend = computed<LegendItem[]>(() => {
    const p = this.store.prices();
    return [
      { key: 'low', label: 'nízká', color: 'var(--price-low)' },
      { key: 'medium', label: 'střední', color: 'var(--price-medium)' },
      { key: 'high', label: 'vysoká', color: 'var(--price-high)' },
      { key: 'sell', label: 'prodej', color: 'var(--sell)', swatch: 'strip' },
      { key: 'buy', label: 'nákup', color: 'var(--charge)', swatch: 'strip' },
      { key: 'planned', label: 'naplánováno', color: 'var(--ink-soft)', swatch: 'planned', fixed: true },
      { key: 'good', label: 'vhodné pro prodej', color: 'var(--sell)', swatch: 'wash' },
      { key: 'bad', label: `nevhodné – dodávka uzavřená (pod ${num2(p?.exportCloseBelow)} Kč)`, color: 'var(--danger)', swatch: 'wash' },
      { key: 'min', label: `prodej od ${num2(p?.sellMinPrice)} Kč`, color: 'var(--sell)', swatch: 'dash' },
    ];
  });

  protected readonly weatherLegend = computed<LegendItem[]>(() => {
    const w = this.store.weather();
    return [
      { key: 'quality', label: 'kvalita', color: 'var(--accent)' },
      { key: 'sunny', label: `slunečno do ${num2(w?.sunnyThreshold)}`, color: 'var(--success)', swatch: 'dash' },
      { key: 'storm', label: `bouřka nad ${num2(w?.stormThreshold)}`, color: 'var(--danger)', swatch: 'dash' },
      { key: 'past', label: 'proběhlé hodiny', color: 'var(--faint)', swatch: 'wash' },
      { key: 'now', label: 'teď', color: 'var(--danger)', swatch: 'dash' },
    ];
  });

  protected readonly modeLegend = computed<LegendItem[]>(() => {
    const items: LegendItem[] = [
      { key: 'SELF_USE', label: 'Vlastní spotřeba', color: 'var(--mode-self)' },
      { key: 'FEED_IN_PRIORITY', label: 'Priorita dodávky', color: 'var(--mode-feed)' },
      { key: 'BACKUP', label: 'Záloha', color: 'var(--mode-backup)' },
      { key: 'MANUAL', label: 'Ruční režim', color: 'var(--mode-manual)' },
      { key: 'windows', label: 'dálkově na dobu', color: 'var(--mode-feed)', swatch: 'striped' },
      { key: 'planned', label: 'naplánováno', color: 'var(--ink-soft)', swatch: 'planned' },
      { key: 'sell', label: 'prodej', color: 'var(--sell)' },
      { key: 'buy', label: 'nákup', color: 'var(--charge)' },
    ];
    if (!this.store.timeline()?.supplyFixed) {
      items.push({ key: 'supply', label: 'přípojka', color: 'var(--supply-second)' });
    }
    return items;
  });

  protected readonly planLegend: LegendItem[] = [
    ...PLAN_LANES.map((lane) => ({ key: lane.id, label: lane.label, color: lane.color })),
    { key: 'planned', label: 'naplánováno', color: 'var(--ink-soft)', swatch: 'diamond' },
    { key: 'executed', label: 'provedeno', color: 'var(--ink-soft)', swatch: 'line' },
  ];

  protected readonly weatherRange = signal<'ahead' | 'day'>(stored('weather.range', 'ahead') === 'day' ? 'day' : 'ahead');

  /** From now (today only) or the whole day picked. */
  protected readonly weatherWindow = computed(() => {
    const day = this.store.weatherDay();
    if (this.weatherRange() === 'ahead' && day === this.store.currentDay()) {
      const ref = this.store.refTime();
      const hour = ref - (ref % 3_600_000);
      return { from: hour, to: hour + 24 * 3_600_000 };
    }
    return {
      from: Date.parse(zonedToIso(day, '00:00', getZone())),
      to: Date.parse(zonedToIso(addDays(day, 1), '00:00', getZone())),
    };
  });

  protected readonly priceSummary = computed(() => {
    const p = this.store.prices();
    if (!p || !p.slots.length) return '';
    const values = p.slots.map((s) => s.price);
    const avg = values.reduce((a, b) => a + b, 0) / values.length;
    const top = p.slots.reduce((a, b) => (b.price > a.price ? b : a));
    const low = p.slots.reduce((a, b) => (b.price < a.price ? b : a));
    return `Průměr ${num2(avg)} Kč/kWh, nejdráž ${price(top.price)} v ${time(top.start)}, nejlevněji ${price(low.price)} v ${time(low.start)}.`;
  });

  /** What remote control still has ahead of it on the day shown below: the running window or session, armed plans. */
  protected readonly upcoming = computed<PlannedSegment[]>(() => {
    const o = this.o();
    const t = this.store.timeline();
    if (!o || !t || this.store.bottomDay() < this.store.currentDay()) return [];
    const now = new Date(Math.max(Date.now(), Date.parse(t.dayStart))).toISOString();
    const list: PlannedSegment[] = [];
    const w = o.mode.window;
    if (w?.endsAt && w.mode) {
      list.push({ from: now, to: w.endsAt, color: MODE_COLOR[w.mode], striped: true, text: `${MODE_LABELS[w.mode]} (dálkově)` });
    }
    const s = o.session;
    if (s?.endsAt) {
      const sell = s.kind === 'DISCHARGE';
      list.push({ from: now, to: s.endsAt, color: sell ? 'var(--sell)' : 'var(--charge)', striped: false,
        text: sell ? 'Prodej do sítě' : 'Nabíjení ze sítě (nákup)' });
    }
    const sale = this.store.selling()?.current;
    if (sale?.state === 'ARMED') {
      list.push({ from: sale.start, to: sale.end, color: 'var(--sell)', striped: false, text: 'Prodej do sítě' });
    }
    const buy = this.store.charging()?.current;
    if (buy?.state === 'ARMED') {
      list.push({ from: buy.start, to: buy.end, color: 'var(--charge)', striped: false, text: 'Nákup ze sítě' });
    }
    const dayStart = Date.parse(t.dayStart);
    const dayEnd = Date.parse(t.dayEnd);
    return list.filter((p) => Date.parse(p.to) > dayStart && Date.parse(p.from) < dayEnd);
  });

  protected readonly modeNote = computed(() => {
    const t = this.store.timeline();
    if (!t) return '';
    if (t.liveModeMismatch) return 'Aktuální trvalý režim se neshoduje s poslední zaznamenanou změnou – nejspíš se měnil, když aplikace neběžela.';
    if (!t.modes.length) return 'Pro tento den nejsou zaznamenané změny režimu – zaznamenávají se od spuštění aplikace.';
    return '';
  });

  protected readonly warnings = computed(() => {
    const o = this.o();
    if (!o) return [];
    const list: string[] = [];
    if (o.connectivity.modbusEnabled && !o.connectivity.modbusAvailable) {
      list.push('Střídač neodpovídá přes Modbus – hodnoty jsou jen z cloudu.');
    }
    if (!o.connectivity.cloudEnabled) {
      list.push('SolaX Cloud není dostupný – režimy, prodej a nabíjení se zapisují trvale přes Modbus a aplikace je po skončení vrací.');
    }
    if (!o.connectivity.weatherConfigured) {
      list.push('Předpověď počasí není nastavená (weather.key) – rozhodování podle počasí se přeskakuje.');
    }
    if (o.modbusBudget.used >= o.modbusBudget.limit - 2) {
      list.push(`Zápisy přes Modbus: ${o.modbusBudget.used} z ${o.modbusBudget.limit} za posledních 12 hodin.`);
    }
    return list;
  });

  protected setWeatherRange(range: 'ahead' | 'day'): void {
    this.weatherRange.set(range);
    remember('weather.range', range);
  }

  /** "dnes", "zítra" or the date. */
  protected title(day: string): string {
    const current = this.store.currentDay();
    if (day === current) return 'dnes';
    if (day === addDays(current, 1)) return 'zítra';
    return shortDay(day);
  }

  protected readonly bottomLabel = computed(() => {
    const day = this.store.bottomDay();
    const t = this.title(day);
    return t === 'dnes' || t === 'zítra' ? `${t}, ${dayLabel(day)}` : dayLabel(day);
  });
}
