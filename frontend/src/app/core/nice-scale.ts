/**
 * Round axis bounds and ticks (1, 2, 2.5 or 5 times a power of ten), so a chart reads
 * 0 - 4 - 8 - 12 - 16 instead of 0 - 3,85 - 7,7 - 11,55 - 15,4.
 */
export function niceScale(min: number, max: number, count: number): { min: number; max: number; ticks: number[] } {
  if (max <= min) max = min + 1;
  const power = 10 ** Math.floor(Math.log10((max - min) / count));
  const steps = [power / 10, power, power * 10].flatMap((p) => [1, 2, 2.5, 5].map((m) => m * p));
  const intervals = (s: number) => Math.ceil(max / s - 1e-9) - Math.floor(min / s + 1e-9);
  const finest = (limit: number) => steps.find((s) => intervals(s) <= limit) ?? 10 * power;
  // the finest round step within the asked count; one interval more when that would waste over 30 % of the height
  let step = finest(count);
  if ((intervals(step) * step) / (max - min) > 1.3) step = finest(count + 1);
  const lo = Math.floor(min / step + 1e-9) * step;
  const hi = Math.ceil(max / step - 1e-9) * step;
  const ticks: number[] = [];
  for (let v = lo; v <= hi + step / 2; v += step) ticks.push(Math.round(v / step) * step);
  return { min: lo, max: hi, ticks };
}
