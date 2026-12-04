import { TestBed } from '@angular/core/testing';
import { BarChart } from './bar-chart';

function setup(hidden: string[] = []) {
  const fixture = TestBed.createComponent(BarChart);
  fixture.componentRef.setInput('categories', [
    { key: '1', label: '1. 12.', title: 'pondělí 1. prosince' },
    { key: '2', label: '2. 12.', title: 'úterý 2. prosince' },
  ]);
  fixture.componentRef.setInput('series', [
    { key: 'yield', label: 'vyrobeno', color: 'orange', values: [10, 20] },
    { key: 'export', label: 'do sítě', color: 'blue', values: [4, 8] },
  ]);
  fixture.componentRef.setInput('hidden', new Set(hidden));
  fixture.componentRef.setInput('format', (v: number) => `${v} kWh`);
  return fixture;
}

describe('BarChart', () => {
  it('draws a bar per day and visible series and explains a day on hover', async () => {
    const fixture = setup();
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelectorAll('rect[fill]').length).toBe(4);

    const svg = el.querySelector('svg')!;
    svg.getBoundingClientRect = () => ({ left: 0, top: 0, width: 600, height: 240, right: 600, bottom: 240, x: 0, y: 0, toJSON: () => ({}) });
    svg.dispatchEvent(new PointerEvent('pointermove', { clientX: 500, clientY: 100 }));
    await fixture.whenStable();

    const tip = el.querySelector('.chart-tip')!;
    expect(tip.textContent).toContain('úterý 2. prosince');
    expect(tip.textContent).toContain('20 kWh');
    expect(tip.textContent).toContain('8 kWh');
  });

  it('leaves out series switched off', async () => {
    const fixture = setup(['export']);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(Array.from(el.querySelectorAll('rect[fill]')).map((r) => r.getAttribute('fill'))).toEqual(['orange', 'orange']);
  });
});
