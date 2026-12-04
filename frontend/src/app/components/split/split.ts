import { Component, ElementRef, inject, input, signal } from '@angular/core';
import { ChartTip } from '../../core/chart-tip';

/** One part of a value that two supplies (or more sources) add up to. */
export interface SplitPart {
  label: string;
  value: number;
  /** How the part came about - a price, what it covers. */
  note?: string;
}

/**
 * A value with the parts it is made of shown on hover (or focus): what the metered grid and
 * the second supply each contributed, negative parts included, and the total they add up to.
 */
@Component({
  selector: 'app-split',
  imports: [ChartTip],
  template: `
    <span class="value" tabindex="0" [attr.aria-describedby]="open() ? id : null"
          (mouseenter)="show()" (mouseleave)="open.set(false)" (focus)="show()" (blur)="open.set(false)">
      <ng-content />
    </span>
    @if (open()) {
      <div class="chart-tip" [id]="id" role="tooltip" [appChartTip]="anchor()">
        <strong>{{ title() }}</strong>
        <dl>
          @for (p of parts(); track p.label) {
            <dt>{{ p.label }}</dt>
            <dd [class.negative]="p.value < 0">{{ format()(p.value) }}</dd>
            @if (p.note) {
              <dd class="part-note">{{ p.note }}</dd>
            }
          }
          <dt class="total">Celkem</dt>
          <dd class="total" [class.negative]="total() < 0">{{ format()(total()) }}</dd>
        </dl>
      </div>
    }
  `,
  styles: `
    :host { display: inline-block; }
    .value { cursor: help; border-bottom: 1px dotted var(--line-strong); }
    .value:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; border-radius: 3px; }
    /* the box sits inside the cell or tile it explains - it must not take over their colour and weight */
    .chart-tip { text-align: left; color: var(--ink); font-weight: 400; font-size: var(--step--1); font-variant-numeric: tabular-nums; }
    .chart-tip strong { color: var(--ink); font-weight: 700; }
    .chart-tip dd.negative { color: var(--danger); }
    .chart-tip dd.part-note { grid-column: 1 / -1; margin: -0.1rem 0 0.25rem; font-weight: 400; color: var(--muted); white-space: normal; max-width: 26rem; }
    .chart-tip .total { border-top: 1px solid var(--line); padding-top: 0.25rem; margin-top: 0.15rem; }
    .chart-tip dt.total { color: var(--ink); font-weight: 700; }
  `,
})
export class Split {
  private static next = 0;

  readonly title = input.required<string>();
  readonly parts = input.required<SplitPart[]>();
  readonly total = input.required<number>();
  readonly format = input.required<(value: number) => string>();

  protected readonly id = `split-${Split.next++}`;
  protected readonly open = signal(false);
  protected readonly anchor = signal(0);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  protected show(): void {
    this.anchor.set(this.host.nativeElement.offsetWidth / 2);
    this.open.set(true);
  }
}
