import { Component, computed, input, signal } from '@angular/core';
import { hostWidth } from '../../core/chart-width';
import { ChartTip } from '../../core/chart-tip';
import { origin, time } from '../../core/format';
import { Plan } from '../../core/models';

export const PLAN_LANES = [
  { id: 'battery', label: 'Baterie', color: 'var(--success)' },
  { id: 'weather', label: 'Počasí', color: 'var(--warning)' },
  { id: 'export', label: 'Limit dodávky', color: 'var(--danger)' },
  { id: 'selling', label: 'Prodej', color: 'var(--sell)' },
  { id: 'charging', label: 'Nákup', color: 'var(--charge)' },
];

interface Item {
  x: number;
  w: number | null;
  y: number;
  color: string;
  failed: boolean;
  done: boolean;
  title: string;
  detail: string;
}

/**
 * What the modules intend to do today and what they did: a row per module, planned checks as
 * diamonds, windows as bars, executed actions as ticks underneath; plus the list of what comes
 * next.
 */
@Component({
  selector: 'app-plan-chart',
  imports: [ChartTip],
  template: `
    @if (geometry(); as g) {
      <svg class="chart-svg" [attr.viewBox]="'0 0 ' + g.width + ' ' + g.height" [attr.height]="g.height"
           (pointermove)="hover($event)" (pointerleave)="cursor.set(null)" role="img" aria-label="Plánované a provedené akce">
        @for (lane of g.lanes; track lane.id) {
          <text x="0" [attr.y]="lane.y + 4" class="lane-label">{{ lane.label }}</text>
          <line class="lane" [attr.x1]="g.left" [attr.x2]="g.width - 8" [attr.y1]="lane.y" [attr.y2]="lane.y" />
        }
        @for (it of g.items; track $index) {
          @if (it.w != null) {
            <rect [attr.x]="it.x" [attr.y]="it.y - 4" [attr.width]="it.w" height="8" rx="3" [attr.fill]="it.color" opacity="0.55" />
          } @else if (it.done) {
            <rect [attr.x]="it.x - 1" [attr.y]="it.y + 6" width="2.5" height="9" [attr.fill]="it.failed ? 'var(--danger)' : it.color" />
          } @else {
            <rect [attr.x]="it.x - 5" [attr.y]="it.y - 5" width="10" height="10" rx="2" [attr.fill]="it.color"
                  [attr.transform]="'rotate(45 ' + it.x + ' ' + it.y + ')'" class="mark" />
          }
        }
        @for (h of g.hours; track h.x) {
          <text [attr.x]="h.x" [attr.y]="g.height - 4" [attr.text-anchor]="h.anchor">{{ h.text }}</text>
        }
        @if (g.now != null) {
          <line class="now" [attr.x1]="g.now" [attr.x2]="g.now" y1="2" [attr.y2]="g.height - 16" />
        }
      </svg>
      @if (tip(); as t) {
        <div class="chart-tip" [appChartTip]="t.x" [style.--tip-accent]="t.color">
          @for (r of t.rows; track $index) {
            <strong [class.next]="!$first">{{ r.title }}</strong>
            @if (r.detail) { <p class="note">{{ r.detail }}</p> }
          }
          @if (t.rows.length > 1) {
            <p class="note overlap">Tmavší úsek je tam, kde se okna překrývají – platí obě zároveň.</p>
          }
        </div>
      }
    }

    @if (showUpcoming()) {
    <ol class="upcoming">
      @for (u of upcoming(); track $index) {
        <li>
          <time>{{ u.time }}</time>
          <span class="who" [style.color]="u.color">{{ u.who }}</span>
          <span class="what">{{ u.title }}@if (u.detail) {<span class="detail">{{ u.detail }}</span>}</span>
        </li>
      } @empty {
        <li class="muted empty">Do konce dne už není nic naplánováno.</li>
      }
    </ol>
    }
  `,
  styles: `
    :host { display: block; position: relative; }
    .lane { stroke: var(--line); stroke-width: 1; }
    .lane-label { font-size: 11px; fill: var(--ink-soft); font-weight: 600; }
    .mark { stroke: var(--surface); stroke-width: 1.5; }
    .now { stroke: var(--danger); stroke-width: 1.5; stroke-dasharray: 3 3; }
    .chart-tip .next { margin-top: 0.5rem; }
    .chart-tip .overlap { color: var(--muted); font-style: italic; }
    .upcoming { list-style: none; margin: 0.75rem 0 0; padding: 0; display: grid; gap: 0.1rem; }
    .upcoming li { display: grid; grid-template-columns: 3.2rem 7.5rem 1fr; gap: 0.6rem; padding: 0.45rem 0; border-top: 1px solid var(--line); font-size: var(--step--1); }
    .upcoming time { color: var(--muted); }
    .upcoming li.empty { display: block; }
    .who { font-weight: 700; }
    .what { display: grid; }
    .detail { color: var(--muted); }
    @media (max-width: 560px) { .upcoming li { grid-template-columns: 3rem 1fr; } .who { grid-column: 2; } .what { grid-column: 2; } }
  `,
})
export class PlanChart {
  readonly plan = input<Plan | null>(null);
  readonly dayStart = input<string | null>(null);
  readonly dayEnd = input<string | null>(null);
  /** The moment treated as now, epoch millis; default the server's now. */
  readonly at = input<number | null>(null);
  /** The list of what comes next - pointless for a past day. */
  readonly showUpcoming = input(true);
  /** Switched off in the legend: a module's lane (battery, weather, ...), planned or executed. */
  readonly hidden = input<ReadonlySet<string>>(new Set());

  protected readonly width = hostWidth();
  protected readonly cursor = signal<{ x: number; y: number } | null>(null);

  protected readonly geometry = computed(() => {
    const plan = this.plan();
    const startIso = this.dayStart();
    const endIso = this.dayEnd();
    if (!plan || !startIso || !endIso) return null;

    const width = this.width();
    const compact = width < 560;
    const left = compact ? 84 : 112;
    const plotWidth = width - left - 8;
    const start = Date.parse(startIso);
    const end = Date.parse(endIso);
    const x = (iso: string) => left + ((Math.min(end, Math.max(start, Date.parse(iso))) - start) / (end - start)) * plotWidth;

    const hidden = this.hidden();
    const lanes = PLAN_LANES.filter((lane) => !hidden.has(lane.id)).map((lane, i) => ({ ...lane, y: 14 + i * 32 }));
    const laneOf = (module: string) => lanes.find((l) => l.id === module);
    const items: Item[] = [];

    for (const a of hidden.has('planned') ? [] : plan.planned) {
      const lane = laneOf(a.module);
      if (!lane) continue;
      items.push({
        x: x(a.at), w: a.until ? Math.max(2, x(a.until) - x(a.at)) : null, y: lane.y, color: lane.color,
        failed: false, done: false,
        title: `${time(a.at)}${a.until ? '–' + time(a.until) : ''} ${a.title}`, detail: a.detail ?? '',
      });
    }
    for (const e of hidden.has('executed') ? [] : plan.executed) {
      const lane = laneOf(e.module);
      if (!lane) continue;
      items.push({
        x: x(e.ts), w: null, y: lane.y, color: lane.color, failed: !e.success, done: true,
        title: `${time(e.ts)} ${e.title}`, detail: e.detail ?? '',
      });
    }

    const height = 14 + lanes.length * 32 + 6;
    const step = compact ? 6 : 3;
    const hours = [];
    for (let h = 0; h <= 24; h += step) {
      const hx = left + (h / 24) * plotWidth;
      hours.push({ x: hx, text: String(h).padStart(2, '0'), anchor: h === 0 ? 'start' : h === 24 ? 'end' : 'middle' });
    }
    const now = this.at() ?? Date.parse(plan.now);
    return { width, height, left, lanes, items, hours, now: now >= start && now <= end ? x(new Date(now).toISOString()) : null };
  });

  /** Everything under the pointer on the nearest lane - overlapping windows (the darker parts) all of them, the shorter first. */
  protected readonly tip = computed(() => {
    const c = this.cursor();
    const g = this.geometry();
    if (!c || !g) return null;
    const hits = g.items
      .map((it) => {
        const dy = Math.abs((it.done ? it.y + 10 : it.y) - c.y);
        const dx = it.w != null ? (c.x >= it.x && c.x <= it.x + it.w ? 0 : Math.min(Math.abs(c.x - it.x), Math.abs(c.x - it.x - it.w))) : Math.abs(c.x - it.x);
        return { it, d: Math.max(dx, dy) };
      })
      .filter((h) => h.d < 12)
      .sort((a, b) => a.d - b.d);
    if (!hits.length) return null;

    const nearest = hits[0];
    const rows = hits
      .filter((h) => h.it.y === nearest.it.y && h.it.done === nearest.it.done && h.d <= nearest.d + 2)
      .sort((a, b) => (a.it.w ?? 0) - (b.it.w ?? 0))
      .map((h) => h.it);
    const first = rows[0];
    return {
      x: c.x,
      rows: rows.map((r) => ({ title: r.title, detail: r.detail })),
      color: first.failed ? 'var(--danger)' : first.color,
    };
  });

  protected readonly upcoming = computed(() => {
    const plan = this.plan();
    if (!plan) return [];
    const now = this.at() ?? Date.parse(plan.now);
    const hidden = this.hidden();
    return plan.planned
      .filter((a) => Date.parse(a.until ?? a.at) >= now && a.module !== 'export' && !hidden.has(a.module))
      .slice(0, 8)
      .map((a) => ({
        time: time(a.at),
        who: origin(a.module),
        color: PLAN_LANES.find((l) => l.id === a.module)?.color ?? 'var(--ink)',
        title: a.title + (a.until ? ` do ${time(a.until)}` : ''),
        detail: a.detail,
      }));
  });

  protected hover(event: PointerEvent): void {
    const g = this.geometry();
    if (!g) return;
    const svg = event.currentTarget as SVGSVGElement;
    const rect = svg.getBoundingClientRect();
    const scale = g.width / rect.width;
    this.cursor.set({ x: (event.clientX - rect.left) * scale, y: (event.clientY - rect.top) * scale });
  }
}
