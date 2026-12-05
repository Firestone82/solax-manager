import { Component, computed, inject, input, signal } from '@angular/core';
import { CHART_FRAME } from '../../core/chart-frame';
import { hostWidth } from '../../core/chart-width';
import { ChartTip } from '../../core/chart-tip';
import { niceScale } from '../../core/nice-scale';

export interface BarCategory {
  key: string;
  /** under the axis (thinned out when crowded) */
  label: string;
  /** heading of the tooltip */
  title: string;
}

export interface BarSeries {
  key: string;
  label: string;
  color: string;
  values: (number | null)[];
}

/**
 * Grouped bars - one group per category (a day), one bar per visible series - with a tooltip
 * listing the group's values on hover. Series switched off in the legend are left out and the
 * rest get the room.
 */
@Component({
  selector: 'app-bar-chart',
  imports: [ChartTip],
  template: `
    @if (geometry(); as g) {
      <svg class="chart-svg" [attr.viewBox]="'0 0 ' + g.width + ' ' + g.height" [attr.height]="g.height"
           (pointermove)="hover($event)" (pointerleave)="cursor.set(null)" role="img" [attr.aria-label]="label()">
        @for (t of g.ticks; track t.y) {
          <line class="grid-line" [attr.x1]="g.left" [attr.x2]="g.width - g.right" [attr.y1]="t.y" [attr.y2]="t.y" />
          <text [attr.x]="g.left - 6" [attr.y]="t.y + 3" text-anchor="end">{{ t.label }}</text>
        }
        @if (cursor() != null) {
          <rect class="hover" [attr.x]="g.left + cursor()! * g.groupW" [attr.y]="g.top" [attr.width]="g.groupW" [attr.height]="g.plotHeight" />
        }
        @for (b of g.bars; track $index) {
          <rect [attr.x]="b.x" [attr.y]="b.y" [attr.width]="b.w" [attr.height]="b.h" [attr.fill]="b.color" [attr.rx]="g.radius" />
        }
        <line class="axis" [attr.x1]="g.left" [attr.x2]="g.width - g.right" [attr.y1]="g.zero" [attr.y2]="g.zero" />
        @for (l of g.labels; track l.x) {
          <text [attr.x]="l.x" [attr.y]="g.height - 6" text-anchor="middle">{{ l.text }}</text>
        }
      </svg>

      @if (tip(); as t) {
        <div class="chart-tip" [appChartTip]="t.x">
          <strong>{{ t.title }}</strong>
          <dl>
            @for (r of t.rows; track r.label) {
              <dt><i class="dot" [style.background]="r.color"></i>{{ r.label }}</dt><dd>{{ r.value }}</dd>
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
    .axis { stroke: var(--line-strong); }
    .hover { fill: var(--ink); opacity: 0.06; pointer-events: none; }
    .dot { display: inline-block; width: 0.55rem; height: 0.55rem; border-radius: 2px; margin-right: 0.35rem; }
  `,
})
export class BarChart {
  readonly categories = input.required<BarCategory[]>();
  readonly series = input.required<BarSeries[]>();
  readonly hidden = input<ReadonlySet<string>>(new Set());
  readonly format = input<(value: number) => string>((v) => v.toFixed(1));
  readonly tickFormat = input<(value: number) => string>((v) => v.toFixed(0));
  readonly label = input('Graf');
  readonly empty = input('Pro toto období nejsou data.');
  readonly chartHeight = input(240);

  protected readonly width = hostWidth();
  private readonly frame = inject(CHART_FRAME, { optional: true });
  /** Taller while the panel is opened over the whole page. */
  private frameHeight(base: number): number {
    return this.frame ? this.frame.height(base) : base;
  }
  protected readonly cursor = signal<number | null>(null);

  private readonly visible = computed(() => this.series().filter((s) => !this.hidden().has(s.key)));

  protected readonly geometry = computed(() => {
    const cats = this.categories();
    const series = this.visible();
    if (!cats.length) return null;

    const width = this.width();
    const compact = width < 560;
    const height = this.frameHeight(compact ? Math.round(this.chartHeight() * 0.8) : this.chartHeight());
    const left = compact ? 34 : 44;
    const right = 8;
    const top = 10;
    const bottom = 22;
    const plotWidth = width - left - right;
    const plotHeight = height - top - bottom;

    const values = series.flatMap((s) => s.values.filter((v): v is number => v != null));
    const scale = niceScale(Math.min(...values, 0), Math.max(...values, 0) || 1, compact ? 3 : 4);
    const { min, max } = scale;
    const span = max - min || 1;
    const y = (v: number) => top + plotHeight - ((v - min) / span) * plotHeight;
    const zero = y(0);

    const groupW = plotWidth / cats.length;
    const inner = groupW * (cats.length > 40 ? 0.9 : 0.78);
    const barW = series.length ? inner / series.length : 0;
    const bars = cats.flatMap((_, i) =>
      series.map((s, j) => {
        const v = s.values[i] ?? 0;
        return {
          x: left + i * groupW + (groupW - inner) / 2 + j * barW,
          y: v >= 0 ? y(v) : zero,
          w: Math.max(1, barW - (barW > 3 ? 1 : 0)),
          h: Math.max(v === 0 ? 0 : 1, Math.abs(zero - y(v))),
          color: s.color,
        };
      }),
    );

    const ticks = scale.ticks.map((v) => ({ y: y(v), label: this.tickFormat()(v) }));

    const every = Math.max(1, Math.ceil(cats.length / (compact ? 6 : 12)));
    const labels = cats
      .map((c, i) => ({ c, i }))
      .filter(({ i }) => (cats.length - 1 - i) % every === 0)
      .map(({ c, i }) => ({ x: left + (i + 0.5) * groupW, text: c.label }));

    return { width, height, left, right, top, plotHeight, groupW, bars, ticks, labels, zero, radius: Math.min(2, barW / 3) };
  });

  protected readonly tip = computed(() => {
    const i = this.cursor();
    const g = this.geometry();
    if (i == null || !g) return null;
    const cat = this.categories()[i];
    return {
      x: g.left + (i + 0.5) * g.groupW,
      title: cat.title,
      rows: this.visible().map((s) => ({
        label: s.label,
        color: s.color,
        value: s.values[i] == null ? '–' : this.format()(s.values[i]!),
      })),
    };
  });

  protected hover(event: PointerEvent): void {
    const g = this.geometry();
    if (!g) return;
    const svg = event.currentTarget as SVGSVGElement;
    const rect = svg.getBoundingClientRect();
    const x = ((event.clientX - rect.left) / rect.width) * g.width;
    const i = Math.floor((x - g.left) / g.groupW);
    this.cursor.set(i >= 0 && i < this.categories().length ? i : null);
  }
}
