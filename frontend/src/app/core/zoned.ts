/**
 * Converts a wall clock time in a time zone to an instant, without a date library.
 * Two passes settle the zone offset, including around DST changes.
 */
export function zonedToIso(day: string, hhmm: string, zone: string): string {
  const [y, m, d] = day.split('-').map(Number);
  const [hh, mm] = hhmm.split(':').map(Number);
  const wanted = Date.UTC(y, m - 1, d, hh, mm);

  let guess = wanted;
  for (let i = 0; i < 2; i++) {
    guess = wanted - offsetMinutes(guess, zone) * 60_000;
  }
  return new Date(guess).toISOString();
}

function offsetMinutes(instant: number, zone: string): number {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: zone,
    hourCycle: 'h23',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).formatToParts(new Date(instant));
  const get = (type: string) => Number(parts.find((p) => p.type === type)?.value);
  const asUtc = Date.UTC(get('year'), get('month') - 1, get('day'), get('hour'), get('minute'));
  return Math.round((asUtc - Math.floor(instant / 60_000) * 60_000) / 60_000);
}
