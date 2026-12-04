import { afterRenderEffect, Directive, ElementRef, inject, input } from '@angular/core';

const MARGIN = 8;
const GAP = 10;

/**
 * Places a chart's hover box where it covers the least: above the chart (or below it when there
 * is no room above), centred on the hovered point and kept inside the window. Only when neither
 * fits does it sit inside the chart, beside the point. The box sizes to its content.
 *
 * Use on the box element: `<div class="chart-tip" [appChartTip]="x">`, where x is the hovered
 * point in pixels from the left edge of the chart's host element.
 */
@Directive({
  selector: '[appChartTip]',
  host: { '(window:scroll)': 'place()', '(window:resize)': 'place()' },
})
export class ChartTip {
  /** The hovered point, px from the left edge of the chart. */
  readonly appChartTip = input.required<number>();

  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef);

  constructor() {
    afterRenderEffect(() => {
      this.appChartTip();
      this.place();
    });
  }

  protected place(): void {
    const tip = this.element.nativeElement;
    const chart = tip.parentElement;
    if (!chart || typeof window === 'undefined') return;

    const box = chart.getBoundingClientRect();
    const width = tip.offsetWidth;
    const height = tip.offsetHeight;
    const viewWidth = document.documentElement.clientWidth || window.innerWidth;
    const viewHeight = window.innerHeight;
    // the navigation bar sticks to the top of the window and would hide the box
    const header = document.querySelector('app-root header.bar');
    const minTop = Math.max(MARGIN, (header?.getBoundingClientRect().bottom ?? 0) + MARGIN);
    const anchor = box.left + this.appChartTip();
    const clampLeft = (left: number) => Math.max(MARGIN, Math.min(viewWidth - width - MARGIN, left));

    let left = clampLeft(anchor - width / 2);
    let top: number;
    if (box.top - GAP - height >= minTop) {
      top = box.top - GAP - height;
    } else if (box.bottom + GAP + height <= viewHeight - MARGIN) {
      top = box.bottom + GAP;
    } else {
      // no room outside: beside the point, so the point itself stays visible
      top = Math.max(minTop, box.top + MARGIN);
      left = anchor + GAP + width <= viewWidth - MARGIN ? anchor + GAP : clampLeft(anchor - GAP - width);
    }

    tip.style.left = `${Math.round(left)}px`;
    tip.style.top = `${Math.round(top)}px`;
  }
}
