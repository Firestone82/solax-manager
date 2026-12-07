import { TestBed } from '@angular/core/testing';
import { setZone } from '../../core/format';
import { Prices, RemoteSession } from '../../core/models';
import { PriceChart } from './price-chart';

const NOW = Date.parse('2026-12-02T14:00:00Z');

function prices(): Prices {
  const start = Date.parse('2026-12-01T23:00:00Z');
  const slots = Array.from({ length: 96 }, (_, i) => {
    const hour = i / 4;
    const price = hour >= 12 && hour < 13 ? 0.2 : hour >= 19 && hour < 20 ? 9.5 : 3;
    return {
      start: new Date(start + i * 900_000).toISOString(),
      end: new Date(start + (i + 1) * 900_000).toISOString(),
      price,
      level: price > 6 ? 'high' : price < 1 ? 'low' : 'medium',
    };
  });
  return {
    day: '2026-12-02',
    slots,
    plans: [{
      id: 1, day: '2026-12-02', start: '2026-12-02T18:00:00Z', end: '2026-12-02T19:00:00Z',
      peakAt: null, peakPrice: 9.5, averagePrice: 9.5, dischargePower: 4600, stopSoc: null, expectedKwh: 3.9,
      expectedRevenue: 37, manual: false, state: 'ARMED', reason: null, createdAt: '', updatedAt: '',
    }],
    charges: [{
      id: 4, day: '2026-12-02', start: '2026-12-02T03:00:00Z', end: '2026-12-02T04:00:00Z', power: 5000, targetSoc: 80,
      averagePrice: 3, expectedKwh: 5, expectedCost: 15, state: 'DONE', reason: null, createdAt: '', updatedAt: '',
    }],
    sessions: [],
    sellFrom: '16:00', sellTo: '24:00', sellMinPrice: 8,
    morningSellFrom: '06:00', morningSellTo: '10:00', morningSellMinPrice: 12, exportCloseBelow: 0.5, exportOpenAt: 0.8,
    exportFrom: '06:00', exportTo: '21:00', secondSupplyPrice: 0.65,
  };
}

const manualCharge: RemoteSession = {
  id: 2, kind: 'CHARGE', transport: 'CLOUD', origin: 'manual', startedAt: '2026-12-02T01:00:00Z',
  endsAt: '2026-12-02T02:00:00Z', targetSoc: null, power: 5000, restoreMode: null, state: 'ENDED',
  endedAt: '2026-12-02T02:00:00Z', endReason: null, mode: null, managed: false,
};

describe('PriceChart', () => {
  beforeEach(() => setZone('Europe/Prague'));

  it('colours the bars by price level only and puts selling and buying on the strip', async () => {
    const fixture = TestBed.createComponent(PriceChart);
    fixture.componentRef.setInput('prices', prices());
    fixture.componentRef.setInput('sessions', [manualCharge]);
    fixture.componentRef.setInput('at', NOW);
    await fixture.whenStable();

    const el = fixture.nativeElement as HTMLElement;
    const bars = Array.from(el.querySelectorAll('rect[class*="bar-"]'));
    expect(bars.length).toBe(96);
    expect(bars.every((b) => /bar-(low|medium|high)/.test(b.getAttribute('class')!))).toBe(true);
    expect(el.querySelectorAll('rect.bar-low').length).toBe(4);
    expect(el.querySelectorAll('rect.bar-current').length).toBe(1);

    expect(el.querySelectorAll('rect.run.sell.planned').length).toBe(1);
    expect(el.querySelectorAll('rect.run.buy').length).toBe(2);
    expect(el.querySelectorAll('rect.run.buy.planned').length).toBe(0);
    // unsuitable for selling: export closed at 12-13; suitable: 19-20 at 9.5 >= 8 in the selling window
    expect(el.querySelectorAll('rect.bg.bad').length).toBe(1);
    expect(el.querySelectorAll('rect.bg.good').length).toBe(1);
    expect(el.querySelector('line.sell-line')).not.toBeNull();
  });

  it('leaves out what is switched off in the legend', async () => {
    const fixture = TestBed.createComponent(PriceChart);
    fixture.componentRef.setInput('prices', prices());
    fixture.componentRef.setInput('sessions', [manualCharge]);
    fixture.componentRef.setInput('at', NOW);
    fixture.componentRef.setInput('hidden', new Set(['low', 'buy', 'good', 'min']));
    await fixture.whenStable();

    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelectorAll('rect.bar-low.bar-hidden').length).toBe(4);
    expect(el.querySelectorAll('rect.run.buy').length).toBe(0);
    expect(el.querySelectorAll('rect.run.sell').length).toBe(1);
    expect(el.querySelectorAll('rect.bg.good').length).toBe(0);
    expect(el.querySelector('line.sell-line')).toBeNull();
  });

  it('explains a day without prices', async () => {
    const fixture = TestBed.createComponent(PriceChart);
    fixture.componentRef.setInput('prices', { ...prices(), slots: [] });
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('zatím nejsou zveřejněné');
  });
});
