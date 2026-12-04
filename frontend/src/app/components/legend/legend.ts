import { Component, input, model } from '@angular/core';
import { LegendItem } from '../../core/legend';

/** A chart legend; where `toggleable`, its entries switch their series on and off. */
@Component({
  selector: 'app-legend',
  template: `
    <ul class="legend" role="list">
      @for (item of items(); track item.key) {
        <li>
          @if (item.fixed || !toggleable()) {
            <span class="entry fixed">
              <i [class]="'swatch ' + (item.swatch ?? 'box')" [style.--c]="item.color"></i>{{ item.label }}
            </span>
          } @else {
            <button type="button" class="entry" [class.off]="hidden().has(item.key)" [attr.aria-pressed]="!hidden().has(item.key)"
                    [title]="hidden().has(item.key) ? 'Zobrazit' : 'Skrýt'" (click)="toggle(item.key)">
              <i [class]="'swatch ' + (item.swatch ?? 'box')" [style.--c]="item.color"></i>{{ item.label }}
            </button>
          }
        </li>
      }
    </ul>
  `,
  styles: `
    :host { display: block; }
    .legend { list-style: none; margin: 0; padding: 0; display: flex; flex-wrap: wrap; gap: 0.15rem 0.3rem; }
    .entry { display: inline-flex; align-items: center; gap: 0.4rem; padding: 0.2rem 0.45rem; border: 0; border-radius: 6px;
      background: none; color: var(--ink-soft); font: inherit; font-size: var(--step--1); cursor: pointer; }
    button.entry:hover { background: var(--surface-sunk); color: var(--ink); }
    button.entry:focus-visible { outline: 2px solid var(--accent); outline-offset: 1px; }
    .entry.off { color: var(--faint); text-decoration: line-through; }
    .entry.off .swatch { opacity: 0.3; }
    .entry.fixed { cursor: default; padding-left: 0.2rem; padding-right: 0.6rem; }
    .swatch { display: inline-block; width: 0.8rem; height: 0.8rem; border-radius: 3px; background: var(--c); flex-shrink: 0; }
    .swatch.line { height: 3px; border-radius: 2px; }
    .swatch.dash { height: 0; border-top: 2px dashed var(--c); background: none; border-radius: 0; }
    .swatch.wash { background: color-mix(in srgb, var(--c) 28%, transparent); border: 1px solid color-mix(in srgb, var(--c) 45%, transparent); }
    .swatch.strip { height: 0.45rem; }
    .swatch.striped { background-color: var(--c);
      background-image: repeating-linear-gradient(135deg, rgba(255, 255, 255, 0.55) 0 2px, transparent 2px 5px); }
    .swatch.planned { background: color-mix(in srgb, var(--c) 22%, transparent); outline: 1.5px dashed var(--c); outline-offset: -1.5px; }
    .swatch.diamond { width: 0.6rem; height: 0.6rem; border-radius: 2px; transform: rotate(45deg); margin: 0 0.1rem; }
  `,
})
export class Legend {
  readonly items = input.required<LegendItem[]>();
  /** Off where hiding a series would not help (the overview): the entries are plain labels. */
  readonly toggleable = input(true);
  readonly hidden = model<ReadonlySet<string>>(new Set());

  protected toggle(key: string): void {
    const next = new Set(this.hidden());
    if (next.has(key)) next.delete(key);
    else next.add(key);
    this.hidden.set(next);
  }
}
