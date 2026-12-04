import { TestBed } from '@angular/core/testing';
import { setZone } from '../../core/format';
import { Plan } from '../../core/models';
import { PlanChart } from './plan-chart';

describe('PlanChart', () => {
  beforeEach(() => setZone('Europe/Prague'));

  it('lists every overlapping window under the pointer, the shorter one first', async () => {
    const plan = {
      now: '2026-12-04T08:00:00Z',
      planned: [
        { module: 'export', at: '2026-12-04T05:00:00Z', until: '2026-12-04T20:00:00Z', title: 'Kontrola každou čtvrthodinu', detail: 'pod 0,5 Kč/kWh uzavřít' },
        { module: 'export', at: '2026-12-04T10:00:00Z', until: '2026-12-04T13:00:00Z', title: 'Polední přiškrcení – snížený limit dodávky', detail: 'limit 3950 W' },
      ],
      executed: [],
    } as unknown as Plan;
    const fixture = TestBed.createComponent(PlanChart);
    fixture.componentRef.setInput('plan', plan);
    fixture.componentRef.setInput('dayStart', '2026-12-03T23:00:00Z');
    fixture.componentRef.setInput('dayEnd', '2026-12-04T23:00:00Z');
    await fixture.whenStable();

    const el = fixture.nativeElement as HTMLElement;
    const svg = el.querySelector('svg')!;
    const width = Number(svg.getAttribute('viewBox')!.split(' ')[2]);
    svg.getBoundingClientRect = () => ({ left: 0, top: 0, width, height: 200, right: width, bottom: 200, x: 0, y: 0, toJSON: () => ({}) });
    // the export lane is the third one (y = 14 + 2 * 32); 12:00 local
    const left = 112;
    const x = left + (12 / 24) * (width - left - 8);
    svg.dispatchEvent(new PointerEvent('pointermove', { clientX: x, clientY: 78 }));
    await fixture.whenStable();

    const titles = Array.from(el.querySelectorAll('.chart-tip strong')).map((s) => s.textContent);
    expect(titles[0]).toContain('Polední přiškrcení');
    expect(titles[1]).toContain('Kontrola každou čtvrthodinu');
    expect(el.querySelector('.chart-tip .overlap')).not.toBeNull();
  });
});
