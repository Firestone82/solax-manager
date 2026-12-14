import { Anomaly } from './models';

/** One anomaly across refreshes: one still going on today keeps its kind and start while it grows. */
export function anomalyKey(a: Anomaly): string {
  return `${a.kind}|${a.start}`;
}

/** The anomalies not seen yet, the worst first. */
export function unseenAnomalies(recent: readonly Anomaly[], seen: ReadonlySet<string>): Anomaly[] {
  return recent
    .filter((a) => !seen.has(anomalyKey(a)))
    .sort((a, b) => (a.severity === b.severity ? 0 : a.severity === 'WARNING' ? -1 : 1));
}

/** "1 nové upozornění", "3 nová upozornění", "5 nových upozornění". */
export function newAlerts(count: number): string {
  const word = count === 1 ? 'nové upozornění' : count >= 2 && count <= 4 ? 'nová upozornění' : 'nových upozornění';
  return `${count} ${word}`;
}

/** Stored seen keys, whatever was there before. */
export function parseSeen(value: string): Set<string> {
  try {
    const list = JSON.parse(value);
    return new Set(Array.isArray(list) ? list.filter((k) => typeof k === 'string') : []);
  } catch {
    return new Set();
  }
}
