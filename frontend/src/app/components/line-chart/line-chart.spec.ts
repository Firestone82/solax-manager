import { TestBed } from '@angular/core/testing';
import { setZone } from '../../core/format';
import { LineChart } from './line-chart';

const FROM = Date.parse('2026-12-03T23:00:00Z'); // midnight in Prague
const HOUR = 3_600_000;

function setup(hidden: string[] = []) {
  const fixture = TestBed.createComponent(LineChart);
  fixture.componentRef.setInput('times', [FROM + 10 * HOUR, FROM + 12 * HOUR, FROM + 14 * HOUR]);
  fixture.componentRef.setInput('from', FROM);
  fixture.componentRef.setInput('to', FROM + 24 * HOUR);
  fixture.componentRef.setInput('series', [
    { key: 'load', label: 'spotřeba', color: 'grey', values: [400, 500, 600] },
    { key: 'export', label: 'do sítě', color: 'blue', values: [0, 1800, 300] },
    { key: 'soc', label: 'nabití baterie', color: 'green', values: [40, 60, 80], axis: 'right' },
  ]);
  fixture.componentRef.setInput('hidden', new Set(hidden));
  fixture.componentRef.setInput('format', (v: number, s: { axis?: string }) => (s.axis === 'right' ? `${v} %` : `${v} W`));
  return fixture;
}

describe('LineChart', () => {
  beforeEach(() => setZone('Europe/Prague'));

  it('draws the series with a percentage axis and shows the moment under the pointer', async () => {
    const fixture = setup();
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelectorAll('polyline.line').length).toBe(3);
    expect(el.textContent).toContain('100 %');

    const svg = el.querySelector('svg')!;
    const width = Number(svg.getAttribute('viewBox')!.split(' ')[2]);
    svg.getBoundingClientRect = () => ({ left: 0, top: 0, width, height: 260, right: width, bottom: 260, x: 0, y: 0, toJSON: () => ({}) });
    const x = 48 + ((12 * HOUR) / (24 * HOUR)) * (width - 48 - 38);
    svg.dispatchEvent(new PointerEvent('pointermove', { clientX: x, clientY: 100 }));
    await fixture.whenStable();

    const tip = el.querySelector('.chart-tip')!;
    expect(tip.textContent).toContain('12:00');
    expect(tip.textContent).toContain('1800 W');
    expect(tip.textContent).toContain('60 %');
  });

  it('shades stretches of time, a minute one still visible, the picked one stronger', async () => {
    const fixture = setup();
    fixture.componentRef.setInput('bands', [
      { key: 'idle', from: FROM + 11 * HOUR, to: FROM + 13 * HOUR, tone: 'notice', label: 'baterie stála' },
      { key: 'jump', from: FROM + 3 * HOUR, to: FROM + 3 * HOUR + 60_000, tone: 'warning', active: true },
      { key: 'tomorrow', from: FROM + 30 * HOUR, to: FROM + 31 * HOUR, tone: 'notice' },
    ]);
    await fixture.whenStable();
    const bands = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('rect.band'));

    expect(bands.length).toBe(2);
    const [idle, jump] = bands;
    expect(idle.querySelector('title')?.textContent).toBe('baterie stála');
    expect(Number(idle.getAttribute('width'))).toBeGreaterThan(20);
    expect(jump.classList).toContain('active');
    expect(jump.classList).toContain('warning');
    expect(Number(jump.getAttribute('width'))).toBe(6);
  });

  it('leaves out series switched off, and the right axis with them', async () => {
    const fixture = setup(['soc', 'export']);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(Array.from(el.querySelectorAll('polyline.line')).map((l) => l.getAttribute('stroke'))).toEqual(['grey']);
    expect(el.textContent).not.toContain('%');
  });
});
