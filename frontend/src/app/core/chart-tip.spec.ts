import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ChartTip } from './chart-tip';

@Component({
  imports: [ChartTip],
  template: `<div class="chart"><div class="chart-tip" [appChartTip]="x">tip</div></div>`,
})
class Host {
  x = 300;
}

function rect(left: number, top: number, width: number, height: number): DOMRect {
  return { left, top, width, height, right: left + width, bottom: top + height, x: left, y: top, toJSON: () => ({}) } as DOMRect;
}

describe('ChartTip', () => {
  function place(chartTop: number, chartHeight: number) {
    const fixture = TestBed.createComponent(Host);
    const el = fixture.nativeElement as HTMLElement;
    const chart = el.querySelector<HTMLElement>('.chart')!;
    const tip = el.querySelector<HTMLElement>('.chart-tip')!;
    chart.getBoundingClientRect = () => rect(100, chartTop, 600, chartHeight);
    Object.defineProperty(tip, 'offsetWidth', { value: 200 });
    Object.defineProperty(tip, 'offsetHeight', { value: 80 });
    Object.defineProperty(window, 'innerHeight', { value: 900, configurable: true });
    Object.defineProperty(document.documentElement, 'clientWidth', { value: 1200, configurable: true });
    fixture.detectChanges();
    return tip;
  }

  it('goes above the chart, centred on the point', () => {
    const tip = place(400, 250);
    expect(tip.style.top).toBe(`${400 - 10 - 80}px`);
    expect(tip.style.left).toBe(`${100 + 300 - 100}px`);
  });

  it('goes below the chart when there is no room above', () => {
    const tip = place(20, 250);
    expect(tip.style.top).toBe(`${20 + 250 + 10}px`);
  });

  it('stays beside the point inside the chart when it fits neither above nor below', () => {
    const tip = place(20, 840);
    expect(tip.style.left).toBe(`${100 + 300 + 10}px`);
  });
});
