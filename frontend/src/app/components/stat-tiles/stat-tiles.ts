import { Component, computed, inject } from '@angular/core';
import { DashboardStore } from '../../core/dashboard.store';
import { num1, num2, time } from '../../core/format';

interface Tile {
  label: string;
  value: string;
  unit?: string;
  notes: string[];
  /** 0-100 when the value has a ceiling worth drawing it against */
  bar?: number;
  barColor?: string;
  /** shown at the right end of the bar when the value itself is not that share */
  barLabel?: string;
  /** takes a whole row when the tiles are two to a row */
  wide?: boolean;
  /** shown on hover */
  hint?: string;
  /** a coloured label in the tile's corner, e.g. the price level */
  badge?: { text: string; color: string };
  /** small labelled figures under the value, e.g. the day's lowest and highest price */
  extras?: { label: string; value: string; color?: string }[];
}

const LEVELS: Record<string, string> = { low: 'nízká', medium: 'střední', high: 'vysoká' };
const LEVEL_COLORS: Record<string, string> = { low: 'var(--price-low)', medium: 'var(--price-medium)', high: 'var(--price-high)' };

function pct(value: number | undefined): string | undefined {
  return value == null ? undefined : `${Math.round(value)} %`;
}

/** The current values at a glance, one tile each - as in the original dashboard. */
@Component({
  selector: 'app-stat-tiles',
  template: `
    <div class="grid">
    @for (t of tiles(); track t.label) {
      <div class="tile" [class.wide]="t.wide" [attr.title]="t.hint ?? null" [class.hinted]="!!t.hint">
        <div class="head">
          <span class="label">{{ t.label }}</span>
          @if (t.badge; as b) {
            <span class="badge" [style.--badge]="b.color"><i></i>{{ b.text }}</span>
          }
        </div>
        <span class="value">{{ t.value }}@if (t.unit) {<span class="unit">{{ t.unit }}</span>}</span>
        @if (t.extras?.length) {
          <div class="extras">
            @for (x of t.extras; track x.label) {
              <span class="extra"><span class="x-label" [style.color]="x.color">{{ x.label }}</span> {{ x.value }}</span>
            }
          </div>
        }
        @for (n of t.notes; track n) {
          <span class="note">{{ n }}</span>
        }
        @if (t.bar != null) {
          <div class="meter">
            <div class="bar"><i [style.width.%]="t.bar" [style.background]="t.barColor"></i></div>
            @if (t.barLabel) {
              <span class="share">{{ t.barLabel }}</span>
            }
          </div>
        }
      </div>
    }
    </div>
  `,
  styles: `
    :host { display: block; container-type: inline-size; }
    .grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); grid-auto-rows: 1fr; gap: 0.75rem; height: 100%; }
    .tile.wide { grid-column: span 2; }
    @container (min-width: 34rem) {
      .grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
      .tile.wide { grid-column: auto; }
    }
    .tile {
      display: flex; flex-direction: column; gap: 0.1rem;
      padding: 0.85rem 1rem; border-radius: var(--radius-panel);
      background: var(--surface); border: 1px solid var(--line); box-shadow: var(--shadow);
    }
    .label { font-size: var(--step--1); color: var(--muted); font-weight: 600; }
    .value { font-size: 1.6rem; font-weight: 700; line-height: 1.2; letter-spacing: -0.01em; }
    .unit { font-size: var(--step-0); font-weight: 600; color: var(--muted); margin-left: 0.25rem; }
    .note { font-size: var(--step--1); color: var(--muted); }
    /* one height for every bar, with or without the share next to it */
    .meter { display: flex; align-items: center; gap: 0.5rem; margin-top: auto; padding-top: 0.45rem; height: calc(1.1rem + 0.45rem); box-sizing: border-box; }
    .hinted { cursor: help; }
    .head { display: flex; justify-content: space-between; align-items: center; gap: 0.4rem; min-height: 1.35rem; }
    .badge { display: inline-flex; align-items: center; gap: 0.35rem;
      padding: 0.1rem 0.55rem 0.1rem 0.45rem; border-radius: 999px; font-size: 0.75rem; font-weight: 700;
      color: var(--ink); background: color-mix(in srgb, var(--badge) 20%, transparent); }
    .extras { display: flex; flex-wrap: wrap; gap: 0.1rem 0.9rem; margin-top: 0.15rem; font-size: var(--step--1); color: var(--ink-soft);
      font-variant-numeric: tabular-nums; }
    .x-label { font-weight: 700; }
    .badge i { width: 0.55rem; height: 0.55rem; border-radius: 50%; background: var(--badge); }
    .bar { flex: 1; height: 5px; border-radius: 999px; background: var(--surface-sunk); overflow: hidden; }
    .share { font-size: 0.75rem; font-weight: 700; color: var(--ink-soft); font-variant-numeric: tabular-nums; min-width: 2.6rem; text-align: right; }
    .bar i { display: block; height: 100%; border-radius: 999px; }
  `,
})
export class StatTiles {
  private readonly store = inject(DashboardStore);

  protected readonly tiles = computed<Tile[]>(() => {
    const o = this.store.overview();
    if (!o) return [];
    const s = o.inverter.snapshot;
    const pvPeak = this.store.config()?.pvPeak ?? 0;
    const tiles: Tile[] = [];
    const share = (v: number | null, max: number | null) =>
      v == null || !max ? undefined : Math.max(0, Math.min(100, (v / max) * 100));
    const pw = (w: number | null) => {
      if (w == null) return { value: '–', unit: undefined };
      const abs = Math.abs(w);
      return abs < 1000 ? { value: String(Math.round(abs)), unit: 'W' } : { value: num2(abs / 1000), unit: 'kW' };
    };

    const soc = s.batterySoc;
    tiles.push({
      label: 'Baterie',
      value: soc == null ? '–' : String(soc),
      unit: '%',
      notes: [
        s.batteryPower == null || Math.abs(s.batteryPower) < 40 ? 'v klidu'
          : s.batteryPower > 0 ? `nabíjí ${pw(s.batteryPower).value} ${pw(s.batteryPower).unit}`
            : `vybíjí ${pw(s.batteryPower).value} ${pw(s.batteryPower).unit}`,
      ].filter(Boolean),
      hint: s.batterySoh != null ? `Zdraví baterie ${Math.round(s.batterySoh)} %` : undefined,
      bar: soc ?? undefined,
      barColor: soc == null ? undefined : soc < 25 ? 'var(--danger)' : soc < 50 ? 'var(--warning)' : 'var(--success)',
    });

    const pv = pw(s.pvPower);
    tiles.push({
      label: 'Výroba', ...pv,
      notes: pvPeak ? [`z ${num1(pvPeak / 1000)} kWp`] : [],
      bar: share(s.pvPower, pvPeak), barColor: 'var(--sun)',
      barLabel: pct(share(s.pvPower, pvPeak)),
    });

    if (s.gridPower != null) {
      const g = pw(s.gridPower);
      const exporting = s.gridPower > 40;
      tiles.push({
        label: 'Síť', ...g,
        notes: [Math.abs(s.gridPower) < 40 ? 'bez toku' : exporting ? 'do sítě' : 'ze sítě'],
      });
    }

    if (s.loadPower != null) {
      tiles.push({ label: 'Spotřeba', ...pw(s.loadPower), notes: [] });
    }

    const window = o.mode.window;
    tiles.push({
      label: 'Režim',
      wide: true,
      value: o.mode.effectiveLabel,
      notes: window
        ? [`dálkově do ${time(window.endsAt)}`, `trvale ${o.mode.persistentLabel}`]
        : o.session ? ['běží dálkové řízení'] : [o.inverter.deviceStatusLabel ?? ''].filter(Boolean),
    });

    const price = o.price.current;
    tiles.push({
      label: 'Cena',
      value: price == null ? '–' : num2(price),
      unit: 'Kč/kWh',
      badge: this.level(o.price.level),
      extras: [
        ...(o.price.dayMin ? [{ label: 'min', value: `${num2(o.price.dayMin.price)} v ${time(o.price.dayMin.start)}`, color: 'var(--success)' }] : []),
        ...(o.price.dayMax ? [{ label: 'max', value: `${num2(o.price.dayMax.price)} v ${time(o.price.dayMax.start)}`, color: 'var(--danger)' }] : []),
      ],
      notes: [o.price.next != null ? `další čtvrthodina ${num2(o.price.next)}` : ''].filter(Boolean),
    });

    tiles.push({
      label: 'Dnes', value: num1(o.today.yieldKwh), unit: 'kWh',
      notes: [`do sítě ${num1(o.today.exportKwh)} kWh`, `ze sítě ${num1(o.today.importKwh)} kWh`],
    });

    if (s.exportLimit != null) {
      const exported = Math.max(0, s.gridPower ?? 0);
      const used = share(exported, s.exportLimit) ?? 0;
      tiles.push({
        label: 'Limit dodávky', value: String(s.exportLimit), unit: 'W',
        notes: [exported >= 40 ? `využito ${pw(exported).value} ${pw(exported).unit}` : 'nic se nedodává'],
        bar: used, barColor: used >= 98 ? 'var(--warning)' : 'var(--accent)', barLabel: pct(used),
      });
    }

    tiles.push({
      label: 'Přípojka',
      value: o.supply === 'HIGH' ? 'Měřená síť' : 'Druhá přípojka',
      notes: [o.supplyFixed ? 'bez GPIO – výchozí' : `GPIO ${o.supply}`,
        o.supply === 'LOW' ? `výkup ${num2(o.price.secondSupplyPrice)} Kč` : ''].filter(Boolean),
    });

    return tiles;
  });

  private level(level: string | null): { text: string; color: string } | undefined {
    if (!level) return undefined;
    return { text: LEVELS[level] ?? level, color: LEVEL_COLORS[level] ?? 'var(--faint)' };
  }
}
