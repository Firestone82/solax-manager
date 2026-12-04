import { clock } from '../../core/format';
import { Sample } from '../../core/models';

/** A point of the day's course: power in W, the battery in %. */
export interface CurvePoint {
  /** Epoch millis - the middle of the interval for averaged points. */
  ts: number;
  /** Tooltip heading: the time, or the interval the point averages. */
  title: string;
  pv: number | null;
  load: number | null;
  export: number | null;
  import: number | null;
  soc: number | null;
}

/**
 * The samples (one a minute) as points of the day's course; with `minutes` above 1 averaged
 * over intervals of that length, aligned to the clock (12:00, 12:15, ...), so the line follows
 * the trend instead of every passing cloud and kettle. Export and import are split before
 * averaging, so an interval with both shows both.
 */
export function curvePoints(samples: Sample[], minutes: number): CurvePoint[] {
  const points = samples.map((s) => {
    const ts = Date.parse(s.ts);
    return {
      ts,
      title: clock(ts),
      pv: s.pv,
      load: s.load,
      export: s.grid == null ? null : Math.max(0, s.grid),
      import: s.grid == null ? null : Math.max(0, -s.grid),
      soc: s.soc,
    };
  });
  if (minutes <= 1) return points;

  const size = minutes * 60_000;
  const buckets = new Map<number, CurvePoint[]>();
  for (const p of points) {
    const start = Math.floor(p.ts / size) * size;
    const bucket = buckets.get(start);
    if (bucket) bucket.push(p);
    else buckets.set(start, [p]);
  }
  return [...buckets.entries()]
    .sort((a, b) => a[0] - b[0])
    .map(([start, group]) => ({
      ts: start + size / 2,
      title: `${clock(start)}–${clock(start + size)}`,
      pv: mean(group.map((g) => g.pv)),
      load: mean(group.map((g) => g.load)),
      export: mean(group.map((g) => g.export)),
      import: mean(group.map((g) => g.import)),
      soc: mean(group.map((g) => g.soc)),
    }));
}

function mean(values: (number | null)[]): number | null {
  const known = values.filter((v): v is number => v != null);
  return known.length ? known.reduce((sum, v) => sum + v, 0) / known.length : null;
}
