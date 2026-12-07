import { Component, computed, inject, input, signal } from '@angular/core';
import { CHART_FRAME } from '../../core/chart-frame';
import { hostWidth } from '../../core/chart-width';
import { ChartTip } from '../../core/chart-tip';
import { num2, price, time } from '../../core/format';
import { ChargingPlan, Prices, RemoteSession, SellingPlan } from '../../core/models';

const LEVEL_LABEL: Record<string, string> = { low: 'nízká', medium: 'střední', high: 'vysoká' };

const SELL_STATE: Record<string, string> = { ARMED: 'naplánováno', RUNNING: 'probíhá', DONE: 'hotovo' };
const BUY_STATE: Record<string, string> = { ARMED: 'naplánováno', RUNNING: 'probíhá', DONE: 'hotovo' };

interface Bar {
  x: number;
  y: number;
  w: number;
  h: number;
  cls: string;
}

interface Band {
  x: number;
  w: number;
}

/** A selling or buying stretch on the strip under the bars. */
interface Run {
  kind: 'sell' | 'buy';
  from: number;
  to: number;
  planned: boolean;
  text: string;
}

/**
 * Bar chart of the day's quarter-hour prices. The bars carry only the price heat (level);
 * selling and buying run as a strip along the bottom - solid once they happened, outlined
 * while only planned. Behind the bars: where selling the battery pays (the selling window,
 * at or above the minimum price) and where it does not (export to the metered grid closed);
 * the selling minimum is the dashed line; the running quarter hour is outlined.
 */
@Component({
  selector: 'app-price-chart',
  imports: [ChartTip],
  template: `
    @if (geometry(); as g) {
      <svg class="chart-svg" [attr.viewBox]="'0 0 ' + g.width + ' ' + g.height" [attr.height]="g.height"
           (pointermove)="hover($event)" (pointerleave)="cursor.set(null)" role="img" aria-label="Spotové ceny po čtvrthodinách">
        @for (b of g.good; track b.x) {
          <rect class="bg good" [attr.x]="b.x" [attr.y]="g.top" [attr.width]="b.w" [attr.height]="g.plotHeight" />
        }
        @for (b of g.bad; track b.x) {
          <rect class="bg bad" [attr.x]="b.x" [attr.y]="g.top" [attr.width]="b.w" [attr.height]="g.plotHeight" />
        }

        @for (t of g.ticks; track t.y) {
          <line class="grid-line" [attr.x1]="g.left" [attr.x2]="g.width - g.right" [attr.y1]="t.y" [attr.y2]="t.y" />
          <text [attr.x]="g.left - 6" [attr.y]="t.y + 3" text-anchor="end">{{ t.label }}</text>
        }
        @if (g.zeroLine != null) {
          <line class="zero-line" [attr.x1]="g.left" [attr.x2]="g.width - g.right" [attr.y1]="g.zeroLine" [attr.y2]="g.zeroLine" />
        }

        @for (b of g.bars; track b.x) {
          <rect [attr.class]="b.cls" [attr.x]="b.x" [attr.y]="b.y" [attr.width]="b.w" [attr.height]="b.h" [attr.rx]="g.radius" />
        }
        @if (g.sellLine != null) {
          <line class="sell-line" [attr.x1]="g.left" [attr.x2]="g.width - g.right" [attr.y1]="g.sellLine" [attr.y2]="g.sellLine" />
        }

        <rect class="strip" [attr.x]="g.left" [attr.y]="g.stripY" [attr.width]="g.plotWidth" [attr.height]="g.stripH" rx="3" />
        @for (r of g.runs; track $index) {
          <rect [attr.class]="'run ' + r.kind + (r.planned ? ' planned' : '')" [attr.x]="r.x" [attr.y]="g.stripY"
                [attr.width]="r.w" [attr.height]="g.stripH" rx="3" />
        }

        @if (cursor() != null && g.bars[cursor()!]; as b) {
          <rect class="hover" [attr.x]="b.x - 0.5" [attr.y]="g.top" [attr.width]="b.w + 1" [attr.height]="g.stripY + g.stripH - g.top" />
        }

        @for (l of g.labels; track l.x) {
          <text [attr.x]="l.x" [attr.y]="g.height - 6" [attr.text-anchor]="l.anchor">{{ l.text }}</text>
        }
      </svg>

      @if (tip(); as t) {
        <div class="chart-tip" [appChartTip]="t.x" [style.--tip-accent]="t.accent">
          <strong>{{ t.title }}</strong>
          <dl>
            <dt>Cena</dt><dd>{{ t.price }}</dd>
            @if (t.level) { <dt>Úroveň</dt><dd>{{ t.level }}</dd> }
          </dl>
          @for (n of t.notes; track n) {
            <p class="note">{{ n }}</p>
          }
        </div>
      }
    } @else {
      <p class="chart-empty">{{ emptyMessage() }}</p>
    }
  `,
  styles: `
    :host { display: block; position: relative; }
    .grid-line { stroke: var(--line); stroke-width: 1; }
    .zero-line { stroke: var(--ink-soft); stroke-width: 1.2; }
    .sell-line { stroke: var(--sell); stroke-width: 1.5; stroke-dasharray: 5 4; }
    .bg.good { fill: var(--sell); opacity: 0.12; }
    .bg.bad { fill: var(--danger); opacity: 0.1; }
    .bar-low { fill: var(--price-low); }
    .bar-medium { fill: var(--price-medium); }
    .bar-high { fill: var(--price-high); }
    .bar-current { stroke: var(--ink); stroke-width: 1.5; }
    .bar-hidden { display: none; }
    .strip { fill: var(--surface-sunk); }
    .run.sell { fill: var(--sell); stroke: var(--sell); }
    .run.buy { fill: var(--charge); stroke: var(--charge); }
    .run.planned { fill-opacity: 0.25; stroke-width: 1.5; stroke-dasharray: 3 2; }
    .hover { fill: var(--ink); opacity: 0.07; pointer-events: none; }
  `,
})
export class PriceChart {
  readonly prices = input<Prices | null>(null);
  /** Remote control sessions of the shown day - selling and buying not covered by a plan. */
  readonly sessions = input<RemoteSession[]>([]);
  /** The moment treated as now, epoch millis. */
  readonly at = input<number | null>(null);
  /** Series switched off in the legend: low, medium, high, sell, buy, good, bad, min. */
  readonly hidden = input<ReadonlySet<string>>(new Set());

  protected readonly width = hostWidth();
  private readonly frame = inject(CHART_FRAME, { optional: true });
  /** Taller while the panel is opened over the whole page. */
  private frameHeight(base: number): number {
    return this.frame ? this.frame.height(base) : base;
  }
  protected readonly cursor = signal<number | null>(null);

  protected readonly emptyMessage = computed(() =>
    this.prices() ? 'Ceny pro tento den zatím nejsou zveřejněné (obvykle po 13. hodině předchozího dne).' : 'Načítám ceny…',
  );

  /** Selling and buying of the day: the plans, plus sessions started outside of them. */
  private readonly runs = computed<Run[]>(() => {
    const p = this.prices();
    if (!p) return [];
    const now = this.at() ?? Date.now();
    const runs: Run[] = [];

    const sells = (p.plans ?? []).filter((plan: SellingPlan) => plan.state in SELL_STATE);
    for (const plan of sells) {
      runs.push({
        kind: 'sell', from: Date.parse(plan.start), to: Date.parse(plan.end),
        planned: plan.state === 'ARMED' || Date.parse(plan.start) > now,
        text: `${plan.manual ? 'Ruční prodej' : 'Prodej'} ${time(plan.start)}–${time(plan.end)} – ${SELL_STATE[plan.state]}`,
      });
    }
    const buys = (p.charges ?? []).filter((plan: ChargingPlan) => plan.state in BUY_STATE);
    for (const plan of buys) {
      runs.push({
        kind: 'buy', from: Date.parse(plan.start), to: Date.parse(plan.end),
        planned: plan.state === 'ARMED' || Date.parse(plan.start) > now,
        text: `Nákup ${time(plan.start)}–${time(plan.end)} – ${BUY_STATE[plan.state]}`
          + (plan.targetSoc ? `, do ${plan.targetSoc} %` : ''),
      });
    }
    for (const s of this.sessions()) {
      if (s.origin === 'selling' || s.origin === 'charging') continue;
      const sell = s.kind === 'DISCHARGE';
      const to = s.endedAt ?? s.endsAt ?? new Date(now).toISOString();
      runs.push({
        kind: sell ? 'sell' : 'buy', from: Date.parse(s.startedAt), to: Date.parse(to), planned: false,
        text: `${sell ? 'Vybíjení do sítě' : 'Nabíjení ze sítě'} ${time(s.startedAt)}–${time(to)}`,
      });
    }
    return runs;
  });

  private readonly slots = computed(() => {
    const p = this.prices();
    if (!p) return [];
    const now = this.at() ?? Date.now();
    return p.slots.map((slot) => {
      const start = Date.parse(slot.start);
      const end = Date.parse(slot.end);
      const local = time(slot.start);
      return {
        slot,
        local,
        start,
        end,
        blocked: local >= p.exportFrom && local <= p.exportTo && slot.price < p.exportCloseBelow,
        sellable:
          (local >= p.sellFrom && (p.sellTo === '24:00' || local < p.sellTo) && slot.price >= p.sellMinPrice) ||
          (p.morningSellFrom != null && p.morningSellTo != null && p.morningSellMinPrice != null &&
            local >= p.morningSellFrom && local < p.morningSellTo && slot.price >= p.morningSellMinPrice),
        current: start <= now && now < end,
      };
    });
  });

  protected readonly geometry = computed(() => {
    const points = this.slots();
    const p = this.prices();
    if (!points.length || !p) return null;

    const width = this.width();
    const compact = width < 560;
    const height = this.frameHeight(compact ? 214 : 266);
    const left = compact ? 30 : 42;
    const right = compact ? 6 : 10;
    const top = 12;
    const stripH = 8;
    const bottom = 22 + stripH + 6;
    const plotWidth = width - left - right;
    const plotHeight = height - top - bottom;
    const stripY = top + plotHeight + 6;

    const values = points.map((pt) => pt.slot.price);
    const max = Math.max(...values, 0);
    const min = Math.min(...values, 0);
    const span = max - min || 1;
    const y = (v: number) => top + plotHeight - ((v - min) / span) * plotHeight;
    const barW = plotWidth / points.length;
    const zero = y(0);

    const dayStart = points[0].start;
    const dayEnd = points[points.length - 1].end;
    const xOf = (t: number) => left + ((Math.min(dayEnd, Math.max(dayStart, t)) - dayStart) / (dayEnd - dayStart)) * plotWidth;

    const runsOf = (match: (i: number) => boolean): Band[] => {
      const out: Band[] = [];
      points.forEach((_, i) => {
        if (!match(i)) return;
        const last = out[out.length - 1];
        const x = left + i * barW;
        if (last && Math.abs(last.x + last.w - x) < 0.01) last.w += barW;
        else out.push({ x, w: barW });
      });
      return out;
    };

    const hidden = this.hidden();
    const bars: Bar[] = points.map((pt, i) => {
      const level = pt.slot.level ?? 'medium';
      const cls = ['bar-' + level];
      if (hidden.has(level)) cls.push('bar-hidden');
      if (pt.current) cls.push('bar-current');
      const h = Math.max(1, Math.abs(zero - y(pt.slot.price)));
      return { x: left + i * barW + 0.5, y: pt.slot.price >= 0 ? y(pt.slot.price) : zero, w: Math.max(1, barW - 1), h, cls: cls.join(' ') };
    });

    const tickCount = compact ? 3 : 4;
    const ticks = Array.from({ length: tickCount + 1 }, (_, i) => {
      const v = min + (span * i) / tickCount;
      return { y: y(v), label: v.toFixed(1) };
    });

    const step = compact ? 6 : 3;
    const labels = points
      .map((pt, i) => ({ pt, i }))
      .filter(({ pt }) => pt.local.endsWith(':00') && Number(pt.local.slice(0, 2)) % step === 0)
      .map(({ pt, i }) => ({ x: left + i * barW, text: pt.local.slice(0, 2), anchor: i === 0 ? 'start' : 'middle' }));

    const runs = this.runs()
      .filter((r) => !hidden.has(r.kind) && r.to > dayStart && r.from < dayEnd)
      .map((r) => ({ ...r, x: xOf(r.from), w: Math.max(3, xOf(r.to) - xOf(r.from)) }));

    return {
      width, height, left, right, top, plotWidth, plotHeight, bars, ticks, labels, runs, stripY, stripH,
      radius: Math.min(2, barW / 3),
      zeroLine: min < 0 ? zero : null,
      sellLine: !hidden.has('min') && p.sellMinPrice > min && p.sellMinPrice < max ? y(p.sellMinPrice) : null,
      good: hidden.has('good') ? [] : runsOf((i) => points[i].sellable),
      bad: hidden.has('bad') ? [] : runsOf((i) => points[i].blocked),
      barW,
    };
  });

  protected readonly tip = computed(() => {
    const i = this.cursor();
    const g = this.geometry();
    const pt = i == null ? null : this.slots()[i];
    if (!g || !pt) return null;

    const runs = this.runs().filter((r) => r.from < pt.end && r.to > pt.start);
    const notes = runs.map((r) => r.text);
    if (pt.blocked) notes.push(`Nevhodné pro prodej: pod ${num2(this.prices()!.exportCloseBelow)} Kč/kWh je dodávka do měřené sítě uzavřená.`);
    if (pt.sellable && !runs.some((r) => r.kind === 'sell')) notes.push('Vhodné pro prodej baterie.');

    const x = g.left + (i! + 0.5) * g.barW;
    const run = runs[0];
    return {
      x,
      title: `${pt.local}–${time(pt.slot.end)}`,
      price: price(pt.slot.price),
      level: pt.slot.level ? (LEVEL_LABEL[pt.slot.level] ?? pt.slot.level) : null,
      notes,
      accent: run ? (run.kind === 'sell' ? 'var(--sell)' : 'var(--charge)') : `var(--price-${pt.slot.level ?? 'medium'})`,
    };
  });

  protected hover(event: PointerEvent): void {
    const g = this.geometry();
    if (!g) return;
    const svg = event.currentTarget as SVGSVGElement;
    const rect = svg.getBoundingClientRect();
    const x = ((event.clientX - rect.left) / rect.width) * g.width;
    const i = Math.floor((x - g.left) / g.barW);
    this.cursor.set(i >= 0 && i < g.bars.length ? i : null);
  }
}
