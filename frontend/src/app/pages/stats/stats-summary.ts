import { DailyStats } from '../../core/models';

export interface StatsSummary {
  yieldKwh: number;
  exportKwh: number;
  importKwh: number;
  exportRevenue: number;
  soldKwh: number;
  soldRevenue: number;
  importCost: number;
  /** Share of the production that did not go to the grid, 0-100, null without production. */
  selfConsumption: number | null;
  /** Share of the house consumption not drawn from the grid, 0-100, null without consumption. */
  autarky: number | null;
  net: number;
}

/**
 * Totals of a period. The ratios are worked out day by day from the inverter's energy counters,
 * which do not say where each kWh went, so:
 * - export beyond the day's production (the battery sold to the grid, also by another app)
 *   does not count against self-consumption, and neither does a sale the app made;
 * - the house used production + import + battery discharge - battery charge - export, and the
 *   part of the battery charge production could not have covered came from the grid, not to
 *   the house.
 */
export function summarize(days: DailyStats[]): StatsSummary {
  let yieldKwh = 0, exportKwh = 0, importKwh = 0, exportRevenue = 0, soldKwh = 0, soldRevenue = 0, importCost = 0;
  let selfConsumed = 0, consumption = 0, houseImport = 0;

  for (const d of days) {
    yieldKwh += d.yieldKwh;
    exportKwh += d.exportKwh;
    importKwh += d.importKwh;
    exportRevenue += d.exportRevenue;
    soldKwh += d.soldKwh;
    soldRevenue += d.soldRevenue;
    importCost += d.importCost;

    const pvExport = Math.min(Math.max(0, d.exportKwh - d.soldKwh), d.yieldKwh);
    selfConsumed += d.yieldKwh - pvExport;

    const used = Math.max(0, d.yieldKwh + d.importKwh + d.dischargedKwh - d.chargedKwh - d.exportKwh);
    const gridToBattery = Math.max(0, d.chargedKwh - d.yieldKwh);
    consumption += used;
    houseImport += Math.min(used, Math.max(0, d.importKwh - gridToBattery));
  }

  const ratio = (part: number, whole: number) => (whole > 0.05 ? Math.round(Math.min(1, Math.max(0, part / whole)) * 100) : null);
  return {
    yieldKwh, exportKwh, importKwh, exportRevenue, soldKwh, soldRevenue, importCost,
    selfConsumption: ratio(selfConsumed, yieldKwh),
    autarky: ratio(consumption - houseImport, consumption),
    net: exportRevenue - importCost,
  };
}
