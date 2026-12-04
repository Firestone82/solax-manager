import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DashboardStore } from '../../core/dashboard.store';
import { origin, time } from '../../core/format';

/** What the automation decided and why. */
@Component({
  selector: 'app-activity',
  imports: [FormsModule],
  template: `
    <div class="filters">
      <label class="check">
        <input type="checkbox" [ngModel]="store.onlyChanges()" (ngModelChange)="set($event, store.actionLimit())">
        Jen změny
      </label>
      <label class="limit">
        <span class="visually-hidden">Počet řádků</span>
        <select [ngModel]="store.actionLimit()" (ngModelChange)="set(store.onlyChanges(), +$event)">
          @for (n of limits; track n) {
            <option [value]="n">{{ n }} řádků</option>
          }
        </select>
      </label>
    </div>

    @if (store.actions().length) {
      <ol class="list">
        @for (a of store.actions(); track a.id) {
          <li [class.failed]="!a.success" [class.quiet]="!a.changed && a.success">
            <time [attr.datetime]="a.ts">{{ time(a.ts) }}</time>
            <div>
              <p class="title"><span class="who" [class]="'who ' + a.module">{{ origin(a.module) }}</span> {{ a.title }}</p>
              @if (a.detail) {
                <p class="detail">{{ a.detail }}</p>
              }
            </div>
          </li>
        }
      </ol>
    } @else {
      <p class="muted">{{ store.onlyChanges() ? 'Tento den se nic neměnilo. Vypni „Jen změny“ a uvidíš i kontroly, které nic neudělaly.' : 'Za tento den není žádný záznam.' }}</p>
    }
  `,
  styles: `
    :host { display: block; }
    .filters { display: flex; flex-wrap: wrap; align-items: center; gap: 0.75rem; margin-bottom: 1rem; }
    .check { display: flex; align-items: center; gap: 0.35rem; font-size: var(--step-0); color: var(--ink); }
    .limit { margin-left: auto; }
    .limit select { width: auto; min-height: 2.1rem; }
    .list { list-style: none; margin: 0; padding: 0; display: grid; gap: 0.15rem; }
    li { display: grid; grid-template-columns: 3.2rem 1fr; gap: 0.6rem; padding: 0.55rem 0; border-bottom: 1px solid var(--line); }
    li:last-child { border-bottom: 0; }
    time { color: var(--muted); font-size: var(--step--1); padding-top: 0.1rem; }
    .title { font-weight: 600; }
    .who { font-weight: 700; margin-right: 0.25rem; }
    .who.battery { color: var(--success); }
    .who.weather { color: var(--warning); }
    .who.selling { color: var(--sell); }
    .who.export { color: var(--danger); }
    .who.manual { color: var(--accent); }
    .who.charging { color: var(--charge); }
    .detail { color: var(--ink-soft); font-size: var(--step--1); max-width: 70ch; overflow-wrap: anywhere; }
    li.quiet .title { font-weight: 400; color: var(--ink-soft); }
    li.failed { background: var(--alert-wash); border-radius: var(--radius-control); padding-inline: 0.5rem; }
    li.failed .title { color: var(--alert); }
  `,
})
export class Activity {
  protected readonly store = inject(DashboardStore);
  protected readonly limits = [5, 10, 20, 50, 100];
  protected readonly time = time;
  protected readonly origin = origin;

  protected set(onlyChanges: boolean, limit: number): void {
    this.store.setActionFilter(onlyChanges, limit);
  }
}
