import { Component, inject } from '@angular/core';
import { ChartFrame } from '../../core/chart-frame';

/** The button that opens a chart panel over the whole page, and closes it again. */
@Component({
  selector: 'app-chart-expand',
  template: `
    <button type="button" class="expand" (click)="frame.toggle()"
            [attr.aria-label]="frame.open() ? 'Zavřít' : 'Zobrazit graf přes celou obrazovku'"
            [title]="frame.open() ? 'Zavřít (Esc)' : 'Přes celou obrazovku'">
      @if (frame.open()) {
        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18" /></svg>
      } @else {
        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5" /></svg>
      }
    </button>
  `,
  styles: `
    :host { display: inline-flex; }
    .expand { display: inline-grid; place-items: center; width: var(--switch-height); height: var(--switch-height); padding: 0;
      border: 1px solid var(--line); border-radius: var(--radius-control); background: var(--surface-sunk); color: var(--ink-soft); cursor: pointer; }
    .expand:hover { color: var(--ink); border-color: var(--line-strong); }
    svg { width: 1.05rem; height: 1.05rem; fill: none; stroke: currentColor; stroke-width: 2; stroke-linecap: round; stroke-linejoin: round; }
  `,
})
export class ChartExpand {
  protected readonly frame = inject(ChartFrame);
}
