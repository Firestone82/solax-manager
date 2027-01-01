import { WorkMode } from './models';

/** All times are shown in the installation's zone, whatever the browser's. */
let zone = 'Europe/Prague';

export function setZone(value: string): void {
  zone = value;
}

export function getZone(): string {
  return zone;
}

const timeFormats = new Map<string, Intl.DateTimeFormat>();

function formatter(key: string, options: Intl.DateTimeFormatOptions): Intl.DateTimeFormat {
  const cacheKey = key + zone;
  let f = timeFormats.get(cacheKey);
  if (!f) {
    f = new Intl.DateTimeFormat('cs-CZ', { ...options, timeZone: zone });
    timeFormats.set(cacheKey, f);
  }
  return f;
}

export function time(iso: string | null | undefined): string {
  if (!iso) return '–';
  return formatter('time', { hour: '2-digit', minute: '2-digit' }).format(new Date(iso));
}

export function dayLabel(isoDay: string): string {
  const [y, m, d] = isoDay.split('-').map(Number);
  return formatter('day', { weekday: 'long', day: 'numeric', month: 'long' }).format(new Date(Date.UTC(y, m - 1, d, 12)));
}

export function shortDay(isoDay: string): string {
  const [y, m, d] = isoDay.split('-').map(Number);
  return formatter('short', { day: 'numeric', month: 'numeric' }).format(new Date(Date.UTC(y, m - 1, d, 12)));
}

/** A month, "listopad 2026", from YYYY-MM. */
export function monthLabel(isoMonth: string): string {
  const [y, m] = isoMonth.split('-').map(Number);
  return formatter('month', { month: 'long', year: 'numeric' }).format(new Date(Date.UTC(y, m - 1, 15, 12)));
}

/** A moment as day and time, "4. 12. 21:05". */
export function stamp(iso: string | null | undefined): string {
  if (!iso) return '–';
  return formatter('stamp', { day: 'numeric', month: 'numeric', hour: '2-digit', minute: '2-digit' }).format(new Date(iso));
}

/** Today's date in the installation's zone, YYYY-MM-DD. */
export function today(offsetDays = 0): string {
  return dayOf(Date.now() + offsetDays * 86_400_000);
}

/** The installation's calendar day of a moment, YYYY-MM-DD. */
export function dayOf(ms: number): string {
  const parts = formatter('iso', { year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(new Date(ms));
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? '';
  return `${get('year')}-${get('month')}-${get('day')}`;
}

/** A calendar day moved by whole days, YYYY-MM-DD. */
export function addDays(isoDay: string, days: number): string {
  const [y, m, d] = isoDay.split('-').map(Number);
  const date = new Date(Date.UTC(y, m - 1, d + days, 12));
  return date.toISOString().slice(0, 10);
}

/** Wall clock time of a moment in the installation's zone, HH:MM. */
export function clock(ms: number): string {
  return formatter('clock', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(ms));
}

const number1 = new Intl.NumberFormat('cs-CZ', { maximumFractionDigits: 1, minimumFractionDigits: 1 });
const number2 = new Intl.NumberFormat('cs-CZ', { maximumFractionDigits: 2, minimumFractionDigits: 2 });
const integer = new Intl.NumberFormat('cs-CZ', { maximumFractionDigits: 0 });

/** Power: below 1 kW in W, above in kW with one decimal. */
export function power(watts: number | null | undefined): string {
  if (watts == null) return '–';
  const abs = Math.abs(watts);
  return abs < 1000 ? `${integer.format(abs)} W` : `${number1.format(abs / 1000)} kW`;
}

export function kwh(value: number | null | undefined): string {
  return value == null ? '–' : `${number1.format(value)} kWh`;
}

export function money(value: number | null | undefined, currency = 'CZK'): string {
  if (value == null) return '–';
  return `${number2.format(value)} ${currency === 'CZK' ? 'Kč' : currency}`;
}

export function price(value: number | null | undefined): string {
  return value == null ? '–' : `${number2.format(value)} Kč/kWh`;
}

export function num1(value: number | null | undefined): string {
  return value == null ? '–' : number1.format(value);
}

export function num2(value: number | null | undefined): string {
  return value == null ? '–' : number2.format(value);
}

export function percent(value: number | null | undefined): string {
  return value == null ? '–' : `${integer.format(value)} %`;
}

export const MODE_LABELS: Record<WorkMode, string> = {
  SELF_USE: 'Vlastní spotřeba',
  FEED_IN_PRIORITY: 'Priorita dodávky',
  BACKUP: 'Záloha',
  MANUAL: 'Ruční režim',
};

export const ORIGIN_LABELS: Record<string, string> = {
  battery: 'Hlídač baterie',
  export: 'Limit dodávky',
  weather: 'Počasí',
  selling: 'Prodej',
  charging: 'Nákup',
  manual: 'Ručně',
  inverter: 'Střídač',
  supply: 'Přípojka',
  system: 'Systém',
  report: 'Report',
  modbus: 'Modbus',
};

export function origin(value: string | null | undefined): string {
  if (!value) return 'neznámo';
  return ORIGIN_LABELS[value] ?? value;
}

export function modeLabel(mode: WorkMode | null | undefined): string {
  return mode ? MODE_LABELS[mode] : 'neznámý';
}
