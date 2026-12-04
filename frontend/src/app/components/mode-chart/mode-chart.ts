import { Component, computed, input, signal } from '@angular/core';
import { hostWidth } from '../../core/chart-width';
import { MODE_LABELS, origin, time } from '../../core/format';
import { Timeline, WorkMode } from '../../core/models';

export const MODE_COLOR: Record<WorkMode, string> = {
  SELF_USE: 'var(--mode-self)',
  FEED_IN_PRIORITY: 'var(--mode-feed)',
  BACKUP: 'var(--mode-backup)',
  MANUAL: 'var(--mode-manual)',
};

/** Something remote control is still going to do today - drawn faded. */
export interface PlannedSegment {
  from: string;
  to: string;
  color: string;
  striped: boolean;
  text: string;
}

interface Segment {
  x: number;
  w: number;
  color: string;
  striped: boolean;
  from: number;
  to: number;
  text: string;
  who: string;
  planned?: boolean;
}

interface Lane {
  label: string;
  y: number;
  h: number;
  segments: Segment[];
}

/**
 * The day's work mode on one band: the persistent mode, the remote control windows on top of
 * it (a mode for a while, selling, buying) and which supply the house was on - rebuilt from the
 * recorded changes, the automation's own and the ones made in the SolaX app alike.
 */
@Component({
  selector: 'app-mode-chart',
  template: `
    @if (geometry(); as g) {
      <svg class="chart-svg" [attr.viewBox]="'0 0 ' + g.width + ' ' + g.height" [attr.height]="g.height"
           (pointermove)="hover($event)" (pointerleave)="cursor.set(null)" role="img" aria-label="Režim střídače dnes">
        <defs>
          <pattern id="remote-stripes" width="7" height="7" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
            <line x1="0" y1="0" x2="0" y2="7" class="stripe" />
          </pattern>
        </defs>
        @for (lane of g.lanes; track lane.label) {
          <text [attr.x]="0" [attr.y]="lane.y + lane.h / 2 + 4" class="lane-label">{{ lane.label }}</text>
          <rect class="lane" [attr.x]="g.left" [attr.y]="lane.y" [attr.width]="g.plotWidth" [attr.height]="lane.h" rx="4" />
          @for (s of lane.segments; track s.x) {
            <rect [attr.x]="s.x" [attr.y]="lane.y" [attr.width]="s.w" [attr.height]="lane.h" [attr.fill]="s.color" rx="3"
                  [class.planned]="s.planned" [attr.stroke]="s.planned ? s.color : null" />
            @if (s.striped) {
              <rect [attr.x]="s.x" [attr.y]="lane.y" [attr.width]="s.w" [attr.height]="lane.h" fill="url(#remote-stripes)" rx="3" />
            }
          }
        }
        @for (h of g.hours; track h.x) {
          <line class="tick" [attr.x1]="h.x" [attr.x2]="h.x" [attr.y1]="g.axisY - 4" [attr.y2]="g.axisY" />
          <text [attr.x]="h.x" [attr.y]="g.axisY + 12" [attr.text-anchor]="h.anchor">{{ h.text }}</text>
        }
        @if (g.now != null) {
          <line class="now" [attr.x1]="g.now" [attr.x2]="g.now" [attr.y1]="4" [attr.y2]="g.axisY" />
        }
        @if (cursor() != null) {
          <line class="cursor" [attr.x1]="cursor()!" [attr.x2]="cursor()!" [attr.y1]="4" [attr.y2]="g.axisY" />
        }
      </svg>

      @if (tip(); as t) {
        <div class="chart-tip" [style.left.px]="t.left" [style.top.px]="geometry()!.height + 4">
          <strong>{{ t.time }}</strong>
          <dl>
            @for (r of t.rows; track r.label) {
              <dt>{{ r.label }}</dt><dd>{{ r.value }}</dd>
            }
          </dl>
        </div>
      }
    }
  `,
  styles: `
    :host { display: block; position: relative; }
    .lane { fill: var(--surface-sunk); }
    .planned { fill-opacity: 0.3; stroke-width: 1.5; stroke-dasharray: 4 3; }
    .lane-label { font-size: 11px; fill: var(--ink-soft); font-weight: 600; }
    .stripe { stroke: rgba(255, 255, 255, 0.55); stroke-width: 3; }
    .tick { stroke: var(--line-strong); }
    .now { stroke: var(--danger); stroke-width: 1.5; stroke-dasharray: 3 3; }
    .cursor { stroke: var(--ink-soft); stroke-dasharray: 2 2; }
    .chart-tip { transform: translateX(-50%); min-width: 15rem; }
  `,
})
export class ModeChart {
  readonly timeline = input<Timeline | null>(null);
  /** The rest of what is running or armed, from now on. */
  readonly upcoming = input<PlannedSegment[]>([]);
  /** The moment treated as now, epoch millis; default the server's now. */
  readonly at = input<number | null>(null);
  /**
   * Series switched off in the legend: the work modes (SELF_USE, ...), windows (remote mode
   * windows), sell, buy, planned, supply.
   */
  readonly hidden = input<ReadonlySet<string>>(new Set());

  protected readonly width = hostWidth();
  protected readonly cursor = signal<number | null>(null);

  protected readonly geometry = computed(() => {
    const t = this.timeline();
    if (!t) return null;

    const width = this.width();
    const compact = width < 560;
    const left = compact ? 74 : 112;
    const right = 8;
    const plotWidth = width - left - right;
    const start = Date.parse(t.dayStart);
    const end = Date.parse(t.dayEnd);
    const x = (iso: string) => left + ((Math.min(end, Math.max(start, Date.parse(iso))) - start) / (end - start)) * plotWidth;
    const seg = (from: string, to: string, color: string, striped: boolean, text: string, who: string): Segment => ({
      x: x(from), w: Math.max(1.5, x(to) - x(from)), color, striped, from: Date.parse(from), to: Date.parse(to), text, who,
    });

    const lanes: Lane[] = [];
    let y = 4;
    const lane = (label: string, h: number, segments: Segment[]) => {
      lanes.push({ label, y, h, segments });
      y += h + 8;
    };

    const hidden = this.hidden();
    lane(compact ? 'Trvale' : 'Trvalý režim', 26, t.modes
      .filter((m) => !hidden.has(m.mode))
      .map((m) => seg(m.from, m.to, MODE_COLOR[m.mode], false, MODE_LABELS[m.mode], m.origin ? origin(m.origin) : 'zjištěno')));

    const remote: Segment[] = hidden.has('windows') ? [] : t.windows
      .filter((w) => !hidden.has(w.mode))
      .map((w) => seg(w.from, w.to, MODE_COLOR[w.mode], true, `${MODE_LABELS[w.mode]} (dálkově)`, w.origin ? origin(w.origin) : ''));
    t.sessions.forEach((s) => {
      const to = s.endedAt ?? s.endsAt ?? t.now;
      const sell = s.kind === 'DISCHARGE';
      if (hidden.has(sell ? 'sell' : 'buy')) return;
      remote.push(seg(s.startedAt, to, sell ? 'var(--sell)' : 'var(--charge)', false,
        sell ? 'Prodej do sítě' : 'Nabíjení ze sítě (nákup)', origin(s.origin)));
    });
    if (!hidden.has('planned')) {
      this.upcoming().forEach((p) => {
        if (Date.parse(p.to) > Date.parse(p.from)) {
          remote.push({ ...seg(p.from, p.to, p.color, p.striped, p.text, 'plán'), planned: true });
        }
      });
    }
    lane(compact ? 'Dálkově' : 'Dálkové řízení', 26, remote);

    if (!t.supplyFixed && t.supply.length && !hidden.has('supply')) {
      lane('Přípojka', 10, t.supply.map((s) =>
        seg(s.from, s.to, s.state === 'HIGH' ? 'var(--supply-metered)' : 'var(--supply-second)', false,
          s.state === 'HIGH' ? 'Měřená síť' : 'Druhá přípojka', '')));
    }

    const axisY = y + 2;
    const step = compact ? 6 : 3;
    const hours: { x: number; text: string; anchor: string }[] = [];
    for (let h = 0; h <= 24; h += step) {
      const at = new Date(start + h * 3_600_000).toISOString();
      const hx = x(at);
      hours.push({ x: hx, text: String(h).padStart(2, '0'), anchor: h === 0 ? 'start' : h === 24 ? 'end' : 'middle' });
    }

    const now = this.at() ?? Date.parse(t.now);
    return {
      width, height: axisY + 18, left, plotWidth, lanes, hours, axisY, start, end,
      now: now >= start && now <= end ? x(new Date(now).toISOString()) : null,
    };
  });

  protected readonly tip = computed(() => {
    const cx = this.cursor();
    const g = this.geometry();
    if (cx == null || !g) return null;
    const at = g.start + ((cx - g.left) / g.plotWidth) * (g.end - g.start);
    const rows = g.lanes.map((lane) => {
      const s = lane.segments.filter((seg) => at >= seg.from && at < seg.to).pop();
      return { label: lane.label, value: s ? `${s.text}${s.who ? ' – ' + s.who : ''}` : '–' };
    });
    return { left: Math.max(120, Math.min(g.width - 130, cx)), time: time(new Date(at).toISOString()), rows };
  });

  protected hover(event: PointerEvent): void {
    const g = this.geometry();
    if (!g) return;
    const svg = event.currentTarget as SVGSVGElement;
    const rect = svg.getBoundingClientRect();
    const x = ((event.clientX - rect.left) / rect.width) * g.width;
    this.cursor.set(x >= g.left && x <= g.left + g.plotWidth ? x : null);
  }
}
