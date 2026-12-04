import { DailyStats } from '../../core/models';
import { summarize } from './stats-summary';

function day(values: Partial<DailyStats>): DailyStats {
  return {
    day: '2026-12-01', yieldKwh: 0, exportKwh: 0, importKwh: 0, chargedKwh: 0, dischargedKwh: 0, exportMeteredKwh: 0,
    exportSecondKwh: 0, exportRevenue: 0, importCost: 0, soldKwh: 0, soldRevenue: 0, minSoc: null, maxSoc: null, ...values,
  };
}

describe('summarize', () => {
  it('works out self-consumption and self-sufficiency of an ordinary day', () => {
    // 10 kWh made, 4 exported, 3 into the battery and back out at night, 5 bought
    const s = summarize([day({ yieldKwh: 10, exportKwh: 4, chargedKwh: 3, dischargedKwh: 3, importKwh: 5, exportRevenue: 8, importCost: 20 })]);
    expect(s.selfConsumption).toBe(60);
    expect(s.autarky).toBe(55); // the house used 11, 5 of it from the grid
    expect(s.net).toBe(-12);
  });

  it('stays within 0-100 % when the battery is charged from and sold to the grid', () => {
    // the real 4 December: little sun, the battery charged from the grid and sold outside the app
    const s = summarize([day({ yieldKwh: 2.1, exportKwh: 4.6, chargedKwh: 8.9, dischargedKwh: 8.4, importKwh: 14.7 })]);
    expect(s.selfConsumption).toBe(0);
    expect(s.autarky).toBe(32);
  });

  it('does not count a sale of the battery against self-consumption', () => {
    const s = summarize([day({ yieldKwh: 5, exportKwh: 6, soldKwh: 5, chargedKwh: 5, dischargedKwh: 8, importKwh: 2 })]);
    expect(s.selfConsumption).toBe(80);
  });

  it('has no ratios without energy', () => {
    const s = summarize([]);
    expect(s.selfConsumption).toBeNull();
    expect(s.autarky).toBeNull();
  });
});
