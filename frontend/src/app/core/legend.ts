import { effect, signal, WritableSignal } from '@angular/core';
import { remember, stored } from './dashboard.store';

/** How a legend entry is drawn. */
export type Swatch = 'box' | 'line' | 'dash' | 'wash' | 'strip' | 'striped' | 'planned' | 'diamond';

/**
 * One entry of a chart legend.
 *
 * @param key    what the chart hides when the entry is switched off
 * @param fixed  explains a style rather than a series - shown, but cannot be switched off
 */
export interface LegendItem {
  key: string;
  label: string;
  color: string;
  swatch?: Swatch;
  fixed?: boolean;
}

/**
 * The series switched off in one chart, remembered in the browser. Call it in a field
 * initializer (it needs an injection context for the effect that stores it).
 */
export function hiddenSeries(chart: string): WritableSignal<ReadonlySet<string>> {
  let initial: string[] = [];
  try {
    initial = JSON.parse(stored('legend.' + chart, '[]'));
  } catch {
    initial = [];
  }
  const hidden = signal<ReadonlySet<string>>(new Set(initial));
  effect(() => remember('legend.' + chart, JSON.stringify([...hidden()])));
  return hidden;
}
