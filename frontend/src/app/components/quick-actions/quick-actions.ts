import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiService } from '../../core/api.service';
import { DashboardStore } from '../../core/dashboard.store';
import { OperationService } from '../../core/operations';
import { dayOf, MODE_LABELS, origin, shortDay, time } from '../../core/format';
import { Accepted, WorkMode } from '../../core/models';

/**
 * Work mode by hand, in two groups because they behave differently: the persistent mode stays
 * until something changes it; a mode for a while runs under remote control for a set time and
 * hands the inverter back on its own. Selling and buying have cards of their own.
 */
@Component({
  selector: 'app-quick-actions',
  imports: [FormsModule],
  template: `
    <div class="sections">
    <section class="group">
      <header class="card-head">
        <h2>Trvalý režim</h2>
      </header>
      @if (persistent(); as p) {
        <p class="state" [style.--mode]="colors[p]">
          <i aria-hidden="true"></i>
          <span>Nastaveno: <strong>{{ labels[p] }}</strong>@if (since(); as s) { <span class="since">{{ s }}</span>}</span>
        </p>
      }
      <p class="hint">Zapíše se do střídače a přežije restart. Běžící režim na dobu se tím ukončí; modul může režim při dalším běhu změnit.</p>
      <div class="buttons">
        @for (mode of modes; track mode) {
          @if (persistent() === mode) {
            <button type="button" class="btn mode current" [class]="'btn mode current ' + mode" disabled aria-pressed="true"
                    [title]="'Střídač už je v režimu ' + labels[mode]">
              <svg viewBox="0 0 16 16" aria-hidden="true"><path d="M3 8.5l3.2 3L13 4.5" /></svg>
              {{ labels[mode] }}
            </button>
          } @else {
            <button type="button" class="btn mode" [class]="'btn mode ' + mode" aria-pressed="false" [class.loading]="pending() === 'p-' + mode"
                    [disabled]="!store.controllable() || busy()" (click)="setPersistent(mode)">{{ labels[mode] }}</button>
          }
        }
      </div>
    </section>

    <div class="sep" aria-hidden="true"></div>

    <section class="group">
      <header class="card-head">
        <h2>Režim na dobu</h2>
        @if (running(); as r) {
          <span class="pill active">{{ r }}</span>
        }
      </header>
      <p class="hint">Dálkovým řízením: běží zvolenou dobu a střídač se pak sám vrátí do trvalého režimu, i kdyby aplikace neběžela. Do nastavení se nic nezapisuje.</p>
      <div class="buttons">
        <label class="duration">
          Na
          <select [(ngModel)]="duration" name="duration" [disabled]="!store.controllable()">
            @for (d of durations; track d.value) {
              <option [ngValue]="d.value">{{ d.label }}</option>
            }
          </select>
        </label>
        @for (mode of modes; track mode) {
          <button type="button" class="btn mode" [class]="'btn mode ' + mode" [class.current]="windowMode() === mode"
                  [class.loading]="pending() === 'w-' + mode"
                  [disabled]="!store.controllable() || busy()" (click)="modeWindow(mode)">{{ labels[mode] }}</button>
        }
      </div>
      <div class="buttons end">
        <button type="button" class="btn danger" [class.loading]="pending() === 'exit'"
                [disabled]="!store.controllable() || !remoteActive() || busy()" (click)="exit()">
          Ukončit dálkové řízení
        </button>
      </div>
    </section>
    </div>

    @if (!store.config()?.allowControl && store.config()) {
      <p class="note">Ovládání z nástěnky je vypnuté v konfiguraci (dashboard.allow-control).</p>
    }
    @if (message(); as m) {
      <p class="message" [class.error]="m.error" role="status">{{ m.text }}</p>
    }

  `,
  styles: `
    :host { display: grid; gap: 1.1rem; align-content: start; container-type: inline-size; }
    .sections { display: grid; gap: 1.1rem; }
    .group { display: grid; gap: 0.55rem; align-content: start; }
    .sep { height: 1px; background: var(--line); }
    @container (min-width: 46rem) {
      /* the separator sits exactly in the middle: two equal halves around it */
      .sections { grid-template-columns: minmax(0, 1fr) 1px minmax(0, 1fr); gap: 0 2rem; }
      .sep { width: 1px; height: auto; }
    }
    .card-head { margin-bottom: 0; }
    h3 { font-size: var(--step-0); }
    .hint, .note { font-size: var(--step--1); color: var(--muted); }
    .note { color: var(--ink-soft); }
    .duration { display: flex; flex-direction: row; align-items: center; gap: 0.4rem; font-size: var(--step--1); color: var(--ink-soft); margin-right: 0.3rem; }
    .duration select { min-height: 2.4rem; padding: 0.2rem 0.5rem; }
    .buttons { display: flex; flex-wrap: wrap; gap: 0.45rem; align-items: center; }
    .buttons.end { justify-content: flex-start; }
    .btn.mode { border-left-width: 4px; }
    .btn.mode.SELF_USE { border-left-color: var(--mode-self); }
    .btn.mode.FEED_IN_PRIORITY { border-left-color: var(--mode-feed); }
    .btn.mode.BACKUP { border-left-color: var(--mode-backup); }
    .btn.mode.current { box-shadow: inset 0 0 0 2px var(--line-strong); font-weight: 700; }
    /* the persistent mode in force: a state, not an action */
    .btn.mode.current[disabled] {
      opacity: 1; cursor: default; color: var(--ink);
      background: color-mix(in srgb, var(--btn-mode) 16%, var(--surface));
      box-shadow: inset 0 0 0 2px color-mix(in srgb, var(--btn-mode) 55%, transparent);
    }
    .btn.mode.current svg { width: 0.9rem; height: 0.9rem; fill: none; stroke: currentColor; stroke-width: 2.2;
      stroke-linecap: round; stroke-linejoin: round; margin-right: 0.15rem; }
    .btn.mode.SELF_USE { --btn-mode: var(--mode-self); }
    .btn.mode.FEED_IN_PRIORITY { --btn-mode: var(--mode-feed); }
    .btn.mode.BACKUP { --btn-mode: var(--mode-backup); }
    .state { display: flex; align-items: center; gap: 0.5rem; margin: 0; font-size: var(--step-0); }
    .state i { width: 0.7rem; height: 0.7rem; border-radius: 50%; background: var(--mode); flex-shrink: 0;
      box-shadow: 0 0 0 3px color-mix(in srgb, var(--mode) 25%, transparent); }
    .since { color: var(--muted); font-size: var(--step--1); margin-left: 0.35rem; }
    .message { font-size: var(--step--1); font-weight: 600; color: var(--success); }
    .message.error { color: var(--danger); }
  `,
})
export class QuickActions {
  private readonly api = inject(ApiService);
  protected readonly store = inject(DashboardStore);

  protected readonly modes: WorkMode[] = ['SELF_USE', 'FEED_IN_PRIORITY', 'BACKUP'];
  protected readonly labels = MODE_LABELS;
  protected readonly colors: Record<WorkMode, string> = {
    SELF_USE: 'var(--mode-self)', FEED_IN_PRIORITY: 'var(--mode-feed)', BACKUP: 'var(--mode-backup)', MANUAL: 'var(--mode-manual)',
  };
  protected readonly durations = [
    { value: 30, label: '30 min' }, { value: 60, label: '1 h' }, { value: 120, label: '2 h' },
    { value: 180, label: '3 h' }, { value: 240, label: '4 h' }, { value: 360, label: '6 h' },
    { value: 0, label: 'do půlnoci' },
  ];

  protected duration = 60;

  private readonly ops = inject(OperationService);
  /** Which button's action runs now. */
  protected readonly pending = signal<string | null>(null);
  protected readonly busy = computed(() => this.pending() !== null || this.ops.running());
  protected readonly message = signal<{ text: string; error: boolean } | null>(null);

  protected readonly persistent = computed(() => this.store.overview()?.mode.persistent ?? null);
  protected readonly windowMode = computed(() => this.store.overview()?.mode.window?.mode ?? null);
  protected readonly remoteActive = computed(() =>
    !!this.store.overview()?.session || !!this.store.overview()?.mode.window || this.store.overview()?.inverter.snapshot.remoteControl === true,
  );

  /** Since when and by whom the persistent mode is set, from the last recorded change. */
  protected readonly since = computed(() => {
    const o = this.store.overview();
    const change = o?.lastModeChange;
    if (!o || !change || change.to !== o.mode.persistent) return null;
    const day = dayOf(Date.parse(change.ts));
    const when = day === this.store.currentDay() ? time(change.ts) : `${shortDay(day)} ${time(change.ts)}`;
    if (change.origin === 'system') return `zjištěno ${when}`;
    if (change.origin === 'inverter') return `od ${when}, změněno mimo aplikaci`;
    return `od ${when}, ${origin(change.origin).toLowerCase()}`;
  });

  /** The mode window running now, as a short label next to its heading. */
  protected readonly running = computed(() => {
    const w = this.store.overview()?.mode.window;
    return w?.mode ? `${MODE_LABELS[w.mode]} do ${time(w.endsAt)}` : null;
  });

  protected setPersistent(mode: WorkMode): Promise<void> {
    return this.act('p-' + mode, `Trvalý režim → ${this.labels[mode]}`, () => this.api.setWorkMode(mode));
  }

  protected modeWindow(mode: WorkMode): Promise<void> {
    return this.act('w-' + mode, `${this.labels[mode]} na dobu`, () => this.api.modeWindow(mode, this.duration > 0 ? this.duration : null));
  }

  protected exit(): Promise<void> {
    return this.act('exit', 'Ukončení dálkového řízení', () => this.api.exitRemoteControl());
  }

  /** Runs the action with the progress dialog; the button spins until it ends. */
  private async act(key: string, title: string, start: () => Promise<Accepted>): Promise<void> {
    this.pending.set(key);
    this.message.set(null);
    try {
      const done = await this.ops.run(title, start);
      if (done) this.message.set({ text: done.message ?? title, error: done.state !== 'DONE' });
    } catch (e) {
      this.message.set({ text: (e as Error).message, error: true });
    } finally {
      this.pending.set(null);
    }
  }
}
