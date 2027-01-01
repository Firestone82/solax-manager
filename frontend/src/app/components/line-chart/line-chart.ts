import { Component, computed, inject, input, signal } from '@angular/core';
import { CHART_FRAME } from '../../core/chart-frame';
import { hostWidth } from '../../core/chart-width';
import { ChartTip } from '../../core/chart-tip';
import { clock } from '../../core/format';
import { niceScale } from '../../core/nice-scale';

export interface LineSeries {
  key: string;
  label: string;
  color: string;
  values: (number | null)[];
  /** right = the percentage axis */
  axis?: 'left' | 'right';
  area?: boolean;
  dashed?: boolean;
}

/** A stretch of time shaded over the chart - something that happened then. */
export interface ChartBand {
  key: string;
  /** Epoch millis. */
  from: number;
  to: number;
  tone: 'warning' | 'notice';
  /** The one picked: shaded stronger, with its edges drawn. */
  active?: boolean;
  /** Shown on hover. */
  label?: string;
}

/** Narrower bands are widened to this (px), so a minute is still seen on a whole day. */
const MIN_BAND = 6;

/**
 * Lines over the time of one day, with a crosshair and the values of the moment under the
 * pointer. A series may use a second axis on the right (0-100 %); stretches of time may be
 * shaded under the lines.
 */
@Component({
  selector: 'app-line-chart',
  imports: [ChartTip],
  template: `
    @if (geometry(); as g) {
      <svg class="chart-svg" [attr.viewBox]="'0 0 ' + g.width + ' ' + g.height" [attr.height]="g.height"
           (pointermove)="hover($event)" (pointerleave)="cursor.set(null)" role="img" [attr.aria-label]="label()">
        @for (t of g.ticks; track t.y) {
          <line class="grid-line" [attr.x1]="g.left" [attr.x2]="g.width - g.right" [attr.y1]="t.y" [attr.y2]="t.y" />
          <text [attr.x]="g.left - 6" [attr.y]="t.y + 3" text-anchor="end">{{ t.left }}</text>
        }
        @if (g.hasRight) {
          @for (t of g.rightTicks; track t.y) {
            <text [attr.x]="g.width - g.right + 6" [attr.y]="t.y + 3" text-anchor="start">{{ t.label }}</text>
          }
        }
        @for (b of g.bands; track b.key) {
          <rect class="band" [class.warning]="b.tone === 'warning'" [class.active]="b.active"
                [attr.x]="b.x" [attr.y]="g.top" [attr.width]="b.width" [attr.height]="g.plotHeight">
            @if (b.label) {
              <title>{{ b.label }}</title>
            }
          </rect>
        }
        @for (s of g.lines; track s.key) {
          @if (s.area) {
            <polygon [attr.points]="s.area" [attr.fill]="s.color" opacity="0.12" />
          }
          <polyline [attr.points]="s.points" [attr.stroke]="s.color" [class.dashed]="s.dashed" class="line" />
        }
        @for (l of g.labels; track l.x) {
          <text [attr.x]="l.x" [attr.y]="g.height - 6" [attr.text-anchor]="l.anchor">{{ l.text }}</text>
        }
        @if (cursor() != null && g.xs[cursor()!] != null) {
          <line class="cross" [attr.x1]="g.xs[cursor()!]" [attr.x2]="g.xs[cursor()!]" [attr.y1]="g.top" [attr.y2]="g.top + g.plotHeight" />
          @for (d of g.dots(cursor()!); track d.key) {
            <circle [attr.cx]="d.x" [attr.cy]="d.y" r="3.5" [attr.fill]="d.color" class="dot" />
          }
        }
      </svg>

      @if (tip(); as t) {
        <div class="chart-tip" [appChartTip]="t.x">
          <strong>{{ t.title }}</strong>
          <dl>
            @for (r of t.rows; track r.label) {
              <dt><i class="key" [style.background]="r.color"></i>{{ r.label }}</dt><dd>{{ r.value }}</dd>
            }
          </dl>
        </div>
      }
    } @else {
      <p class="chart-empty">{{ empty() }}</p>
    }
  `,
  styles: `
    :host { display: block; position: relative; }
    .grid-line { stroke: var(--line); }
    .line { fill: none; stroke-width: 2; stroke-linejoin: round; stroke-linecap: round; }
    .line.dashed { stroke-dasharray: 5 4; stroke-width: 1.7; }
    .cross { stroke: var(--ink-soft); stroke-dasharray: 2 2; }
    .dot { stroke: var(--surface); stroke-width: 1.5; }
    .key { display: inline-block; width: 0.55rem; height: 0.55rem; border-radius: 2px; margin-right: 0.35rem; }
    .band { fill: var(--sun-ink); fill-opacity: 0.1; stroke: var(--sun-ink); stroke-opacity: 0; }
    .band.warning { fill: var(--danger); stroke: var(--danger); }
    .band.active { fill-opacity: 0.24; stroke-opacity: 0.9; stroke-width: 1.5; }
  `,
})
export class LineChart {
  /** Epoch millis of every point. */
  readonly times = input.required<number[]>();
  /** Tooltip heading of each point (e.g. the interval it averages); its time by default. */
  readonly titles = input<string[] | null>(null);
  readonly series = input.required<LineSeries[]>();
  readonly from = input.required<number>();
  readonly to = input.required<number>();
  readonly hidden = input<ReadonlySet<string>>(new Set());
  readonly format = input<(value: number, series: LineSeries) => string>((v) => v.toFixed(0));
  readonly tickFormat = input<(value: number) => string>((v) => v.toFixed(0));
  readonly label = input('Graf');
  readonly empty = input('Pro tento den nejsou data.');
  readonly chartHeight = input(260);
  readonly bands = input<ChartBand[]>([]);

  protected readonly width = hostWidth();
  private readonly frame = inject(CHART_FRAME, { optional: true });
  /** Taller while the panel is opened over the whole page. */
  private frameHeight(base: number): number {
    return this.frame ? this.frame.height(base) : base;
  }
  protected readonly cursor = signal<number | null>(null);

  private readonly visible = computed(() => this.series().filter((s) => !this.hidden().has(s.key)));

  protected readonly geometry = computed(() => {
    const times = this.times();
    if (times.length < 2) return null;
    const series = this.visible();

    const width = this.width();
    const compact = width < 560;
    const hasRight = series.some((s) => s.axis === 'right');
    const height = this.frameHeight(compact ? Math.round(this.chartHeight() * 0.8) : this.chartHeight());
    const left = compact ? 38 : 48;
    const right = hasRight ? (compact ? 30 : 38) : 10;
    const top = 10;
    const bottom = 22;
    const plotWidth = width - left - right;
    const plotHeight = height - top - bottom;

    const leftValues = series.filter((s) => s.axis !== 'right').flatMap((s) => s.values.filter((v): v is number => v != null));
    const tickCount = compact ? 3 : 4;
    const scale = niceScale(Math.min(...leftValues, 0), Math.max(...leftValues, 0) || 1, tickCount);
    const { min } = scale;
    const span = scale.max - min || 1;
    const yLeft = (v: number) => top + plotHeight - ((v - min) / span) * plotHeight;
    const yRight = (v: number) => top + plotHeight - (Math.max(0, Math.min(100, v)) / 100) * plotHeight;
    const span_t = this.to() - this.from();
    const x = (t: number) => left + ((t - this.from()) / span_t) * plotWidth;
    const xs = times.map(x);

    const lines = series.map((s) => {
      const y = s.axis === 'right' ? yRight : yLeft;
      const pts = s.values
        .map((v, i) => (v == null ? null : `${xs[i].toFixed(1)},${y(v).toFixed(1)}`))
        .filter((p): p is string => p != null);
      const base = yLeft(Math.max(0, min));
      const firstX = s.values.findIndex((v) => v != null);
      const lastX = s.values.length - 1 - [...s.values].reverse().findIndex((v) => v != null);
      return {
        key: s.key,
        color: s.color,
        dashed: !!s.dashed,
        points: pts.join(' '),
        area: s.area && firstX >= 0 ? `${xs[firstX].toFixed(1)},${base} ${pts.join(' ')} ${xs[lastX].toFixed(1)},${base}` : null,
      };
    });

    const ticks = scale.ticks.map((v) => ({ y: yLeft(v), left: this.tickFormat()(v) }));
    // the percentage axis keeps its own round steps
    const rightTicks = (compact ? [0, 50, 100] : [0, 25, 50, 75, 100]).map((v) => ({ y: yRight(v), label: `${v} %` }));

    const hoursSpan = Math.round(span_t / 3_600_000);
    const step = compact ? 6 : hoursSpan > 12 ? 3 : 1;
    const labels: { x: number; text: string; anchor: string }[] = [];
    for (let h = 0; h <= hoursSpan; h += step) {
      const t = this.from() + h * 3_600_000;
      const lx = x(t);
      labels.push({ x: lx, text: clock(t), anchor: h === 0 ? 'start' : h === hoursSpan ? 'end' : 'middle' });
    }

    const plotRight = left + plotWidth;
    const bands = this.bands()
      .filter((b) => b.to >= this.from() && b.from <= this.to())
      .map((b) => {
        let x1 = x(Math.max(b.from, this.from()));
        let x2 = x(Math.min(b.to, this.to()));
        if (x2 - x1 < MIN_BAND) {
          const middle = (x1 + x2) / 2;
          x1 = Math.max(left, Math.min(plotRight - MIN_BAND, middle - MIN_BAND / 2));
          x2 = x1 + MIN_BAND;
        }
        return { key: b.key, x: x1, width: x2 - x1, tone: b.tone, active: !!b.active, label: b.label ?? null };
      })
      // the picked one on top
      .sort((a, b) => Number(a.active) - Number(b.active));

    const dots = (i: number) =>
      series
        .filter((s) => s.values[i] != null)
        .map((s) => ({ key: s.key, x: xs[i], y: (s.axis === 'right' ? yRight : yLeft)(s.values[i]!), color: s.color }));

    return { width, height, left, right, top, plotHeight, hasRight, lines, ticks, rightTicks, labels, xs, dots, bands };
  });

  protected readonly tip = computed(() => {
    const i = this.cursor();
    const g = this.geometry();
    if (i == null || !g) return null;
    return {
      x: g.xs[i],
      title: this.titles()?.[i] ?? clock(this.times()[i]),
      rows: this.visible().map((s) => ({
        label: s.label,
        color: s.color,
        value: s.values[i] == null ? '–' : this.format()(s.values[i]!, s),
      })),
    };
  });

  protected hover(event: PointerEvent): void {
    const g = this.geometry();
    if (!g) return;
    const svg = event.currentTarget as SVGSVGElement;
    const rect = svg.getBoundingClientRect();
    const x = ((event.clientX - rect.left) / rect.width) * g.width;
    let best = -1;
    let distance = Infinity;
    g.xs.forEach((px, i) => {
      const d = Math.abs(px - x);
      if (d < distance) {
        best = i;
        distance = d;
      }
    });
    this.cursor.set(best >= 0 && distance < 30 ? best : null);
  }
}
