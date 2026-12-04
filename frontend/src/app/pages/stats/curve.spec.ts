import { setZone } from '../../core/format';
import { Sample } from '../../core/models';
import { curvePoints } from './curve';

function sample(time: string, pv: number, grid: number, load = 500, soc = 50): Sample {
  return { ts: `2026-12-04T${time}:00Z`, pv, grid, load, soc, battery: 0 };
}

describe('curvePoints', () => {
  beforeEach(() => setZone('Europe/Prague'));

  const samples = [
    sample('11:00', 1000, 400),
    sample('11:01', 3000, -200),
    sample('11:14', 2000, 100),
    sample('11:15', 4000, 0, 700, 60),
  ];

  it('keeps every sample without normalization', () => {
    const points = curvePoints(samples, 1);
    expect(points.length).toBe(4);
    expect(points[1]).toMatchObject({ title: '12:01', pv: 3000, export: 0, import: 200 });
  });

  it('averages a quarter hour into one point in its middle, export and import apart', () => {
    const points = curvePoints(samples, 15);
    expect(points.length).toBe(2);
    expect(points[0]).toMatchObject({ title: '12:00–12:15', pv: 2000, export: 500 / 3, import: 200 / 3, load: 500 });
    expect(points[0].ts).toBe(Date.parse('2026-12-04T11:07:30Z'));
    expect(points[1]).toMatchObject({ title: '12:15–12:30', pv: 4000, soc: 60 });
  });

  it('cuts five minute intervals by the clock', () => {
    expect(curvePoints(samples, 5).map((p) => p.title)).toEqual(['12:00–12:05', '12:10–12:15', '12:15–12:20']);
  });
});
