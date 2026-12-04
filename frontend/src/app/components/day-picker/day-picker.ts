import { Component, computed, input, output } from '@angular/core';
import { addDays, shortDay } from '../../core/format';

/**
 * Picks the day a chart shows: today, tomorrow, or any day back to the first one recorded.
 * Compact enough for a card header.
 */
@Component({
  selector: 'app-day-picker',
  template: `
    <div class="segmented" role="group" [attr.aria-label]="label()">
      <button type="button" [class.on]="day() === today()" (click)="dayChange.emit(today())">Dnes</button>
      @if (allowTomorrow()) {
        <button type="button" [class.on]="day() === tomorrow()" (click)="dayChange.emit(tomorrow())">Zítra</button>
      }
    </div>
    <div class="nav">
      <button type="button" class="arrow" aria-label="Předchozí den" [disabled]="day() <= min()" (click)="shift(-1)">‹</button>
      <label class="date" [class.picked]="day() < today()">
        <span class="text">{{ dateLabel() }}</span>
        <input type="date" [attr.aria-label]="label() + ' – datum'" [min]="min()" [max]="max()" [value]="day()"
               (change)="pick($any($event.target).value)">
      </label>
      <button type="button" class="arrow" aria-label="Další den" [disabled]="day() >= max()" (click)="shift(1)">›</button>
    </div>
  `,
  styles: `
    :host { display: inline-flex; align-items: center; gap: 0.4rem; flex-wrap: wrap; }
    .segmented button { padding: 0 0.7rem; }
    .nav { display: inline-flex; align-items: center; box-sizing: border-box; height: var(--switch-height); padding: 3px;
      border: 1px solid var(--line); border-radius: 999px; background: var(--surface-sunk); }
    .arrow { width: 1.8rem; height: 100%; border: 0; background: none; color: var(--ink-soft); font-size: 1.05rem;
      cursor: pointer; border-radius: 999px; }
    .arrow:hover:not(:disabled) { color: var(--ink); background: var(--line); }
    .arrow:disabled { opacity: 0.35; cursor: default; }
    .date { position: relative; display: inline-flex; align-items: center; height: 100%; padding: 0 0.35rem; font-size: var(--step--1);
      font-weight: 600; color: var(--ink-soft); cursor: pointer; min-width: 3.4rem; justify-content: center; }
    .date.picked { color: var(--accent); }
    .date input { position: absolute; inset: 0; opacity: 0; cursor: pointer; width: 100%; }
    .date input::-webkit-calendar-picker-indicator { position: absolute; inset: 0; width: auto; height: auto; cursor: pointer; }
  `,
})
export class DayPicker {
  readonly day = input.required<string>();
  readonly today = input.required<string>();
  readonly min = input.required<string>();
  readonly allowTomorrow = input(true);
  readonly label = input('Den');
  readonly dayChange = output<string>();

  protected readonly tomorrow = computed(() => addDays(this.today(), 1));
  protected readonly max = computed(() => (this.allowTomorrow() ? this.tomorrow() : this.today()));
  protected readonly dateLabel = computed(() => shortDay(this.day()));

  protected shift(days: number): void {
    this.dayChange.emit(addDays(this.day(), days));
  }

  protected pick(value: string): void {
    if (value) this.dayChange.emit(value);
  }
}
