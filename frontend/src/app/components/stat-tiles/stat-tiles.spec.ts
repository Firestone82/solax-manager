import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { DashboardStore } from '../../core/dashboard.store';
import { setZone } from '../../core/format';
import { Overview } from '../../core/models';
import { StatTiles } from './stat-tiles';

function overview(gridPower: number): Overview {
  return {
    time: '2026-12-02T11:00:00Z',
    inverter: {
      snapshot: {
        readAt: '2026-12-02T11:00:00Z', modbus: true, cloud: false, batterySoc: 64, batterySoh: 97, batteryPower: 900,
        batteryTemperature: null, pvPower: 3600, gridPower, loadPower: 700, inverterPower: null, inverterTemperature: null,
        workMode: 'SELF_USE', exportLimit: 4000, remoteControl: false, deviceStatus: null, dailyYield: null,
        dailyExport: null, dailyImport: null, dailyCharged: null, dailyDischarged: null, inverterSn: null,
      },
      workModeLabel: 'Vlastní spotřeba', deviceStatusLabel: null,
    },
    mode: { effective: 'SELF_USE', effectiveLabel: 'Vlastní spotřeba', persistent: 'SELF_USE', persistentLabel: 'Vlastní spotřeba', window: null },
    supply: 'HIGH', supplyLabel: '', supplyFixed: true,
    price: { current: 3, next: 3.2, currentFrom: null, currentTo: null, secondSupplyPrice: 0.65, exportPaysSpot: true, level: 'high' },
    weather: { currentQuality: null, currentLabel: null, nextThreeHours: null, temperature: null },
    session: null, selling: null,
    modbusBudget: { used: 0, limit: 10, nextFreeAt: null, consecutiveFailures: 0 },
    connectivity: { modbusEnabled: true, modbusAvailable: true, cloudEnabled: true, weatherConfigured: true },
    calendar: { season: 'WINTER', dayOff: false, holiday: null },
    today: { day: '2026-12-02', yieldKwh: 5, exportKwh: 1, importKwh: 2 } as Overview['today'],
    lastModeChange: null,
  } as unknown as Overview;
}

function setup(gridPower: number) {
  const store = {
    overview: signal(overview(gridPower)),
    config: signal({ pvPeak: 7200 }),
    prices: signal(null),
    refTime: signal(Date.parse('2026-12-02T11:00:00Z')),
  };
  TestBed.configureTestingModule({ providers: [{ provide: DashboardStore, useValue: store }] });
  return TestBed.createComponent(StatTiles);
}

function tile(el: HTMLElement, label: string): HTMLElement {
  return Array.from(el.querySelectorAll<HTMLElement>('.tile')).find((t) => t.querySelector('.label')?.textContent === label)!;
}

describe('StatTiles', () => {
  beforeEach(() => setZone('Europe/Prague'));

  it('shows how much of the export limit is used, with the share at the right', async () => {
    const fixture = setup(3000);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;

    const limit = tile(el, 'Limit dodávky');
    expect(limit.querySelector('.bar i')!.getAttribute('style')).toContain('width: 75%');
    expect(limit.querySelector('.share')!.textContent).toBe('75 %');
    expect(limit.textContent).toContain('využito');

    expect(tile(el, 'Výroba').querySelector('.share')!.textContent).toBe('50 %');
    // the battery value is the share itself - no second number
    expect(tile(el, 'Baterie').querySelector('.share')).toBeNull();
    expect(tile(el, 'Síť').querySelector('.bar')).toBeNull();
  });

  it('puts the battery health on hover and the price level in colour', async () => {
    const fixture = setup(0);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;

    const battery = tile(el, 'Baterie');
    expect(battery.getAttribute('title')).toBe('Zdraví baterie 97 %');
    expect(battery.textContent).not.toContain('zdraví');

    const badge = tile(el, 'Cena').querySelector<HTMLElement>('.badge')!;
    expect(badge.textContent!.trim()).toBe('vysoká');
    expect(badge.getAttribute('style')).toContain('--price-high');
  });

  it('keeps an empty export bar while nothing is exported', async () => {
    const fixture = setup(-500);
    await fixture.whenStable();
    const limit = tile(fixture.nativeElement as HTMLElement, 'Limit dodávky');
    expect(limit.querySelector('.share')!.textContent).toBe('0 %');
    expect(limit.textContent).toContain('nic se nedodává');
  });
});
