import { niceScale } from './nice-scale';

describe('niceScale', () => {
  it('rounds the bounds and ticks to readable steps', () => {
    expect(niceScale(0, 15.4, 4).ticks).toEqual([0, 5, 10, 15, 20]);
    expect(niceScale(0, 4140, 4).ticks).toEqual([0, 1000, 2000, 3000, 4000, 5000]);
    expect(niceScale(0, 100, 4).ticks).toEqual([0, 25, 50, 75, 100]);
    expect(niceScale(-3, 7, 4)).toEqual({ min: -5, max: 7.5, ticks: [-5, -2.5, 0, 2.5, 5, 7.5] });
    expect(niceScale(0, 28, 4).ticks).toEqual([0, 10, 20, 30]);
  });
});
