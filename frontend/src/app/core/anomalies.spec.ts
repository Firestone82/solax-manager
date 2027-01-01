import { anomalyKey, newAlerts, parseSeen, unseenAnomalies } from './anomalies';
import { Anomaly } from './models';

function anomaly(values: Partial<Anomaly>): Anomaly {
  return {
    day: '2026-12-10', kind: 'SOC_JUMP', severity: 'INFO', start: '2026-12-10T13:30:00Z', end: '2026-12-10T13:31:00Z',
    title: 'Nabití baterie poskočilo nahoru', detail: '', ...values,
  };
}

describe('anomalies', () => {
  it('counts only what has not been seen, the warnings first', () => {
    const seenOne = anomaly({});
    const info = anomaly({ start: '2026-12-11T08:00:00Z' });
    const warning = anomaly({ kind: 'CAPACITY', severity: 'WARNING', start: '2026-12-12T08:00:00Z' });

    const unseen = unseenAnomalies([seenOne, info, warning], new Set([anomalyKey(seenOne)]));

    expect(unseen).toEqual([warning, info]);
  });

  it('recognises an anomaly still going on by its kind and start', () => {
    const before = anomaly({ kind: 'CHARGE_IDLE', end: '2026-12-10T13:40:00Z', detail: '20 min' });
    const now = anomaly({ kind: 'CHARGE_IDLE', end: '2026-12-10T14:10:00Z', detail: '50 min', severity: 'WARNING' });

    expect(unseenAnomalies([now], new Set([anomalyKey(before)]))).toEqual([]);
  });

  it('says how many in Czech', () => {
    expect(newAlerts(1)).toBe('1 nové upozornění');
    expect(newAlerts(3)).toBe('3 nová upozornění');
    expect(newAlerts(7)).toBe('7 nových upozornění');
  });

  it('survives whatever is stored', () => {
    expect(parseSeen('["a","b"]')).toEqual(new Set(['a', 'b']));
    expect(parseSeen('not json')).toEqual(new Set());
    expect(parseSeen('{"a":1}')).toEqual(new Set());
  });
});
