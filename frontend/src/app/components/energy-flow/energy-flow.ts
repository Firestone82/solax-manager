import { Component, computed, input } from '@angular/core';
import { percent, power } from '../../core/format';
import { InverterSnapshot } from '../../core/models';

/** Below this a line counts as idle. */
const IDLE_WATTS = 40;

interface Line {
  /** drawn from the source of the power to its destination */
  path: string;
  active: boolean;
  color: string;
}

/**
 * Where the power is going right now. The inverter sits in the middle with straight lines to
 * the sun, the grid, the house and the battery; a line moves only while power flows along it,
 * in the direction it flows, coloured by what kind of flow it is.
 */
@Component({
  selector: 'app-energy-flow',
  template: `
    <svg viewBox="0 0 360 300" role="img" [attr.aria-label]="summary()">
      @for (l of lines(); track $index) {
        <path class="track" [attr.d]="l.path" />
        @if (l.active) {
          <path class="flow" [attr.d]="l.path" [style.stroke]="l.color" />
        }
      }

      <!-- inverter -->
      <g transform="translate(180 150)">
        <rect class="hub" x="-27" y="-27" width="54" height="54" rx="12" />
        <path class="hub-icon" d="M-13 3 C-8 -9 -3 -9 0 0 C3 9 8 9 13 -3" />
      </g>

      <!-- sun -->
      <g class="node sun" transform="translate(180 48)">
        <circle class="disc" r="30" />
        <circle class="core" r="9" />
        @for (a of rays; track a) {
          <line class="ray" x1="0" y1="-14" x2="0" y2="-19" [attr.transform]="'rotate(' + a + ')'" />
        }
        <text class="value start" x="42" y="-2">{{ pv() }}</text>
        <text class="label start" x="42" y="14">výroba</text>
      </g>

      <!-- grid -->
      <g class="node grid" transform="translate(52 150)">
        <circle class="disc" r="30" />
        <path class="pylon" d="M-9 14 L0 -14 L9 14 M-7 6 H7 M-4 -3 H4 M-12 -9 H12" />
        <text class="value" y="50">{{ grid() }}</text>
        <text class="label" y="66">{{ gridLabel() }}</text>
      </g>

      <!-- house -->
      <g class="node home" transform="translate(308 150)">
        <circle class="disc" r="30" />
        <path class="house" d="M-12 2 L0 -11 L12 2 M-9 0 V12 H9 V0" />
        <text class="value" y="50">{{ load() }}</text>
        <text class="label" y="66">spotřeba</text>
      </g>

      <!-- battery -->
      <g class="node battery" transform="translate(180 252)">
        <circle class="disc" r="30" />
        <rect class="shell" x="-10" y="-15" width="20" height="30" rx="3" />
        <rect class="cap" x="-4" y="-19" width="8" height="4" rx="1" />
        <rect class="level" x="-7" [attr.y]="12 - fill()" width="14" [attr.height]="fill()" rx="1.5" />
        <text class="value start" x="42" y="-2">{{ soc() }}</text>
        <text class="label start" x="42" y="14">{{ batteryLabel() }}</text>
      </g>
    </svg>
  `,
  styles: `
    :host { display: block; }
    svg { width: 100%; max-width: 30rem; height: auto; display: block; margin: 0 auto; overflow: visible; }
    .track { stroke: var(--line-strong); stroke-width: 3; stroke-linecap: round; }
    .flow { stroke-width: 3; stroke-linecap: round; stroke-dasharray: 6 10; animation: run 0.9s linear infinite; }
    @keyframes run { to { stroke-dashoffset: -16; } }
    text { text-anchor: middle; fill: var(--ink); }
    text.start { text-anchor: start; }
    .value { font-size: 16px; font-weight: 700; }
    .label { font-size: 11px; fill: var(--muted); }
    .disc { stroke-width: 2.5; }
    .hub { fill: var(--surface); stroke: var(--line-strong); stroke-width: 2; }
    .hub-icon { fill: none; stroke: var(--ink-soft); stroke-width: 2.5; stroke-linecap: round; }
    .sun .disc { fill: var(--warning-soft); stroke: var(--sun); }
    .sun .core { fill: var(--sun); }
    .sun .ray { stroke: var(--sun); stroke-width: 2.5; stroke-linecap: round; }
    .grid .disc { fill: var(--accent-soft); stroke: var(--accent); }
    .pylon { fill: none; stroke: var(--accent); stroke-width: 2; stroke-linecap: round; stroke-linejoin: round; }
    .home .disc { fill: var(--surface-sunk); stroke: var(--ink-soft); }
    .house { fill: none; stroke: var(--ink-soft); stroke-width: 2; stroke-linecap: round; stroke-linejoin: round; }
    .battery .disc { fill: var(--success-soft); stroke: var(--success); }
    .battery .shell, .battery .cap { fill: none; stroke: var(--success); stroke-width: 2; }
    .battery .level { fill: var(--success); }
  `,
})
export class EnergyFlow {
  readonly snapshot = input<InverterSnapshot | null>(null);

  protected readonly rays = [0, 45, 90, 135, 180, 225, 270, 315];

  protected readonly pv = computed(() => power(this.snapshot()?.pvPower));
  protected readonly load = computed(() => power(this.snapshot()?.loadPower));
  protected readonly grid = computed(() => power(this.snapshot()?.gridPower));
  protected readonly soc = computed(() => percent(this.snapshot()?.batterySoc));
  protected readonly fill = computed(() => Math.round(((this.snapshot()?.batterySoc ?? 0) / 100) * 24));

  protected readonly gridLabel = computed(() => {
    const g = this.snapshot()?.gridPower ?? 0;
    return Math.abs(g) < IDLE_WATTS ? 'síť' : g > 0 ? 'do sítě' : 'ze sítě';
  });

  protected readonly batteryLabel = computed(() => {
    const b = this.snapshot()?.batteryPower ?? 0;
    if (Math.abs(b) < IDLE_WATTS) return 'baterie v klidu';
    return `${b > 0 ? 'nabíjí' : 'vybíjí'} ${power(b)}`;
  });

  protected readonly lines = computed<Line[]>(() => {
    const s = this.snapshot();
    const pv = s?.pvPower ?? 0;
    const battery = s?.batteryPower ?? 0;
    const grid = s?.gridPower ?? 0;
    const load = s?.loadPower ?? 0;

    return [
      { path: 'M180 80 L180 121', active: pv > IDLE_WATTS, color: 'var(--sun)' },
      grid > 0
        ? { path: 'M151 150 L84 150', active: grid > IDLE_WATTS, color: 'var(--accent)' }
        : { path: 'M84 150 L151 150', active: -grid > IDLE_WATTS, color: 'var(--danger)' },
      { path: 'M209 150 L276 150', active: load > IDLE_WATTS, color: 'var(--ink-soft)' },
      battery > 0
        ? { path: 'M180 179 L180 220', active: battery > IDLE_WATTS, color: 'var(--success)' }
        : { path: 'M180 220 L180 179', active: -battery > IDLE_WATTS, color: 'var(--warning)' },
    ];
  });

  protected readonly summary = computed(
    () => `Výroba ${this.pv()}, spotřeba ${this.load()}, baterie ${this.soc()} (${this.batteryLabel()}), síť ${this.grid()} ${this.gridLabel()}`,
  );
}
