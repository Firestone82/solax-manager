import { kwh, power, price, setZone, time } from './format';
import { zonedToIso } from './zoned';

describe('format', () => {
  beforeEach(() => setZone('Europe/Prague'));

  it('shows small power in W and larger in kW', () => {
    expect(power(450)).toBe('450 W');
    expect(power(-3950)).toBe('4,0 kW');
    expect(power(null)).toBe('–');
  });

  it('formats energy and prices the Czech way', () => {
    expect(kwh(12.34)).toBe('12,3 kWh');
    expect(price(8.5)).toBe('8,50 Kč/kWh');
  });

  it('shows times in the installation zone, not the browser zone', () => {
    expect(time('2026-12-02T18:45:00Z')).toBe('19:45');
    expect(time('2026-07-02T18:45:00Z')).toBe('20:45');
  });
});

describe('zonedToIso', () => {
  it('converts winter and summer wall clock times', () => {
    expect(zonedToIso('2026-12-02', '19:00', 'Europe/Prague')).toBe('2026-12-02T18:00:00.000Z');
    expect(zonedToIso('2026-07-02', '19:00', 'Europe/Prague')).toBe('2026-07-02T17:00:00.000Z');
  });

  it('handles the days the clocks change', () => {
    expect(zonedToIso('2026-03-29', '04:00', 'Europe/Prague')).toBe('2026-03-29T02:00:00.000Z');
    expect(zonedToIso('2026-10-25', '04:00', 'Europe/Prague')).toBe('2026-10-25T03:00:00.000Z');
  });
});
