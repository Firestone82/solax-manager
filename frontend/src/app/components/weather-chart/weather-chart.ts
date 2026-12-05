import { Component, computed, inject, input, signal } from '@angular/core';
import { CHART_FRAME } from '../../core/chart-frame';
import { hostWidth } from '../../core/chart-width';
import { ChartTip } from '../../core/chart-tip';
import { num2, time } from '../../core/format';
import { Weather, WeatherHour } from '../../core/models';

/**
 * Line chart of the forecast quality with the automation's two thresholds, as in the original
 * dashboard. Lower is sunnier. The x axis is time, so hours with no recording stay visible as a
 * gap instead of the line being stretched over them; the hours already past are washed over.
 */
@Component({
  selector: 'app-weather-chart',
  imports: [ChartTip],
  template: `
    @if (geometry(); as g) {
      <svg class="chart-svg" [attr.viewBox]="'0 0 ' + g.width + ' ' + g.height" [attr.height]="g.height"
           (pointermove)="hover($event)" (pointerleave)="cursor.set(null)" role="img" aria-label="Kvalita počasí po hodinách">
        @for (t of g.ticks; track t.y) {
          <line class="grid-line" [attr.x1]="g.left" [attr.x2]="g.width - g.right" [attr.y1]="t.y" [attr.y2]="t.y" />
          <text [attr.x]="g.left - 6" [attr.y]="t.y + 3" text-anchor="end">{{ t.label }}</text>
        }
        @if (g.past && !hidden().has('past')) {
          <rect class="past" [attr.x]="g.left" [attr.y]="g.top" [attr.width]="g.past" [attr.height]="g.plotHeight" />
        }
        @if (!hidden().has('sunny')) {
          <line class="sunny" [attr.x1]="g.left" [attr.x2]="g.width - g.right" [attr.y1]="g.sunny" [attr.y2]="g.sunny" />
        }
        @if (!hidden().has('storm')) {
          <line class="storm" [attr.x1]="g.left" [attr.x2]="g.width - g.right" [attr.y1]="g.storm" [attr.y2]="g.storm" />
        }

        @if (!hidden().has('quality')) {
          @for (seg of g.segments; track $index) {
            <polygon class="area" [attr.points]="seg.area" />
            <polyline class="line" [attr.points]="seg.line" />
          }
          @for (d of g.dots; track d.x) {
            <circle [attr.class]="'dot ' + d.cls" [attr.cx]="d.x" [attr.cy]="d.y" r="3" />
          }
        }
        @if (g.now != null && !hidden().has('now')) {
          <line class="now" [attr.x1]="g.now" [attr.x2]="g.now" [attr.y1]="g.top - 4" [attr.y2]="g.top + g.plotHeight" />
          <text class="now-label" [attr.x]="g.now" [attr.y]="g.top - 6">teď</text>
        }
        @if (cursor() != null && g.dots[cursor()!]; as d) {
          <line class="marker" [attr.x1]="d.x" [attr.x2]="d.x" [attr.y1]="g.top" [attr.y2]="g.top + g.plotHeight" />
        }
        @for (l of g.labels; track l.x) {
          <text [attr.x]="l.x" [attr.y]="g.height - 6" [attr.text-anchor]="l.anchor">{{ l.text }}</text>
        }
      </svg>

      @if (tip(); as t) {
        <div class="chart-tip" [appChartTip]="t.x" [style.--tip-accent]="t.accent">
          <strong>{{ t.title }}</strong>
          <dl>
            <dt>Počasí</dt><dd>{{ t.label }}</dd>
            <dt>Kvalita</dt><dd>{{ t.quality }}</dd>
            @if (t.cloud) { <dt>Oblačnost</dt><dd>{{ t.cloud }}</dd> }
            @if (t.temp) { <dt>Teplota</dt><dd>{{ t.temp }}</dd> }
          </dl>
          <p class="note">{{ t.verdict }}</p>
        </div>
      }
    } @else {
      <p class="chart-empty">{{ weather()?.configured === false ? 'Předpověď není nastavená (weather.key).' : 'Pro toto období není zaznamenaná předpověď.' }}</p>
    }
  `,
  styles: `
    :host { display: block; position: relative; }
    .grid-line { stroke: var(--line); }
    .past { fill: var(--faint); opacity: 0.1; }
    .now { stroke: var(--danger); stroke-width: 1.5; stroke-dasharray: 3 3; }
    .now-label { fill: var(--danger); font-size: 10px; font-weight: 700; text-anchor: middle; }
    .sunny { stroke: var(--success); stroke-width: 1.5; stroke-dasharray: 5 4; }
    .storm { stroke: var(--danger); stroke-width: 1.5; stroke-dasharray: 5 4; }
    .area { fill: var(--accent); opacity: 0.13; }
    .line { fill: none; stroke: var(--accent); stroke-width: 2; stroke-linejoin: round; }
    .dot { fill: var(--accent); stroke: var(--surface); stroke-width: 1.5; }
    .dot.sunny { fill: var(--success); }
    .dot.dull { fill: var(--warning); }
    .dot.storm { fill: var(--danger); }
    .marker { stroke: var(--ink-soft); stroke-width: 1; stroke-dasharray: 2 2; }
  `,
})
export class WeatherChart {
  readonly weather = input<Weather | null>(null);
  /** Window shown, epoch millis. */
  readonly from = input.required<number>();
  readonly to = input.required<number>();
  /** The moment treated as now, epoch millis. */
  readonly at = input<number | null>(null);
  /** Series switched off in the legend: quality, sunny, storm, past, now. */
  readonly hidden = input<ReadonlySet<string>>(new Set());

  protected readonly width = hostWidth();
  private readonly frame = inject(CHART_FRAME, { optional: true });
  /** Taller while the panel is opened over the whole page. */
  private frameHeight(base: number): number {
    return this.frame ? this.frame.height(base) : base;
  }
  protected readonly cursor = signal<number | null>(null);

  private readonly hours = computed<WeatherHour[]>(() =>
    (this.weather()?.hours ?? []).filter((h) => {
      const t = Date.parse(h.hour);
      return t >= this.from() && t < this.to();
    }),
  );

  protected readonly geometry = computed(() => {
    const w = this.weather();
    const hours = this.hours();
    if (!w || !hours.length) return null;

    const width = this.width();
    const compact = width < 560;
    const height = this.frameHeight(compact ? 214 : 266);
    const left = compact ? 28 : 36;
    const right = compact ? 8 : 14;
    const top = 18;
    const bottom = 22;
    const plotWidth = width - left - right;
    const plotHeight = height - top - bottom;

    const max = Math.max(...hours.map((h) => h.quality), w.stormThreshold, 6) * 1.1;
    const y = (q: number) => top + plotHeight - (Math.max(0, q) / max) * plotHeight;
    const span = this.to() - this.from();
    const x = (t: number) => left + ((t - this.from()) / span) * plotWidth;
    const centre = (h: WeatherHour) => Date.parse(h.hour) + 30 * 60_000;

    // Split the line where an hour is missing, rather than drawing across the gap.
    const segments: { line: string; area: string }[] = [];
    let current: WeatherHour[] = [];
    const flush = () => {
      if (!current.length) return;
      const pts = current.map((h) => `${x(centre(h)).toFixed(1)},${y(h.quality).toFixed(1)}`);
      const base = top + plotHeight;
      segments.push({
        line: pts.join(' '),
        area: `${x(centre(current[0])).toFixed(1)},${base} ${pts.join(' ')} ${x(centre(current[current.length - 1])).toFixed(1)},${base}`,
      });
      current = [];
    };
    hours.forEach((h, i) => {
      if (i > 0 && Date.parse(h.hour) - Date.parse(hours[i - 1].hour) > 3_600_000) flush();
      current.push(h);
    });
    flush();

    const tickCount = compact ? 3 : 4;
    const ticks = Array.from({ length: tickCount + 1 }, (_, i) => {
      const v = (max * i) / tickCount;
      return { y: y(v), label: v.toFixed(0) };
    });

    const totalHours = Math.round(span / 3_600_000);
    const step = compact ? (totalHours > 26 ? 12 : 6) : totalHours > 26 ? 6 : 3;
    const labels: { x: number; text: string; anchor: string }[] = [];
    for (let h = 0; h <= totalHours; h += 1) {
      const t = this.from() + h * 3_600_000;
      const label = time(new Date(t).toISOString());
      if (Number(label.slice(0, 2)) % step !== 0) continue;
      const lx = x(t);
      labels.push({ x: lx, text: label, anchor: lx < left + 16 ? 'start' : lx > width - right - 16 ? 'end' : 'middle' });
    }

    // the present to the minute: a line, and the time before it washed over
    const ref = this.at() ?? Date.now();
    const inside = ref >= this.from() && ref <= this.to();
    const now = inside ? x(ref) : null;
    const past = ref > this.from() ? Math.min(x(ref), left + plotWidth) - left : null;

    return {
      width, height, left, right, top, plotHeight, segments, ticks, labels, past, now,
      sunny: y(w.sunnyThreshold),
      storm: y(w.stormThreshold),
      dots: hours.map((h) => ({
        x: x(centre(h)),
        y: y(h.quality),
        cls: h.quality > w.stormThreshold ? 'storm' : h.quality <= w.sunnyThreshold ? 'sunny' : 'dull',
      })),
    };
  });

  protected readonly tip = computed(() => {
    const i = this.cursor();
    const g = this.geometry();
    const w = this.weather();
    const h = i == null ? null : this.hours()[i];
    if (!g || !h || !w) return null;

    const verdict = h.quality > w.stormThreshold
      ? 'Hrozí bouřka – automatika drží baterii jako zálohu.'
      : h.quality <= w.sunnyThreshold
        ? 'Slunečno – přebytek se vyplatí dodávat.'
        : 'Zataženo – výroba patří do baterie.';

    return {
      x: g.dots[i!].x,
      title: `${time(h.hour)}–${time(new Date(Date.parse(h.hour) + 3_600_000).toISOString())}`
        + (Date.parse(h.hour) + 3_600_000 <= (this.at() ?? Date.now()) ? ' (proběhlo)' : ''),
      label: h.label,
      quality: num2(h.quality),
      cloud: h.cloudCover != null ? `${Math.round(h.cloudCover)} %` : null,
      temp: h.temperature != null ? `${Math.round(h.temperature)} °C` : null,
      verdict,
      accent: h.quality > w.stormThreshold ? 'var(--danger)' : h.quality <= w.sunnyThreshold ? 'var(--success)' : 'var(--warning)',
    };
  });

  protected hover(event: PointerEvent): void {
    const g = this.geometry();
    if (!g) return;
    const svg = event.currentTarget as SVGSVGElement;
    const rect = svg.getBoundingClientRect();
    const x = ((event.clientX - rect.left) / rect.width) * g.width;
    let best = -1;
    let bestDistance = Infinity;
    g.dots.forEach((d, i) => {
      const distance = Math.abs(d.x - x);
      if (distance < bestDistance) {
        best = i;
        bestDistance = distance;
      }
    });
    this.cursor.set(best >= 0 && bestDistance < 40 ? best : null);
  }
}
