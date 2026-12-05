import { Component, computed, inject, signal, viewChild } from '@angular/core';
import { ApiService } from '../../core/api.service';
import { DashboardStore } from '../../core/dashboard.store';
import { OperationService } from '../../core/operations';
import { money, num2, power, time } from '../../core/format';
import { ArmDialog } from '../arm-dialog/arm-dialog';

const STATE_LABEL: Record<string, string> = {
  DONE: 'hotovo', CANCELLED: 'zrušeno', SKIPPED: 'přeskočeno', FAILED: 'selhalo',
};

/** Buying from the grid into the battery: the planned window and the controls for it. */
@Component({
  selector: 'app-charging-card',
  imports: [ArmDialog],
  template: `
    <header class="card-head">
      <h2>Nákup ze sítě</h2>
      <span [class]="'pill ' + badge().cls">{{ badge().text }}</span>
    </header>

    @if (figures(); as f) {
      <div class="hero" [class.running]="f.running">
        <div class="figures">
          <div><span class="cap">Okno</span><span class="big">{{ f.window }}</span></div>
          <div><span class="cap">Výkon</span><span class="big">{{ f.power }}</span></div>
          <div><span class="cap">Odhad</span><span class="big">{{ f.cost }}</span></div>
        </div>
        <p class="hero-note">{{ f.note }}</p>
      </div>
    } @else {
      <div class="hero idle"><p>{{ idleText() }}</p></div>
    }

    <dl class="facts">
      <div><dt>Cíl nabití</dt><dd>{{ target() }}</dd></div>
      <div><dt>Podrobnosti</dt><dd>{{ reason() }}</dd></div>
      <div><dt>Dálkové řízení</dt><dd>{{ remoteText() }}</dd></div>
    </dl>

    <div class="spacer"></div>
    <div class="buttons">
        @if (open()) {
          <button type="button" class="btn danger" [class.loading]="cancelling()" [disabled]="!store.controllable() || busy()" (click)="cancel()">Zrušit nákup</button>
          <button type="button" class="btn" [disabled]="!store.controllable()" (click)="openDialog(true)">Přeplánovat okno</button>
        } @else {
          <button type="button" class="btn primary" [disabled]="!store.controllable()" (click)="openDialog(false)">Naplánovat nákup</button>
        }
    </div>
    @if (message(); as m) {
      <p class="message" [class.error]="m.error" role="status">{{ m.text }}</p>
    }

    <app-arm-dialog kind="buy" (armed)="message.set({ text: $event, error: false })" />
  `,
  styles: `
    :host { display: flex; flex-direction: column; gap: 0.9rem; height: 100%; container-type: inline-size; }
    .spacer { flex: 1; margin-top: -0.9rem; }
    .hero { padding: 0.9rem 1rem; border-radius: var(--radius-control); border-left: 4px solid var(--charge);
      background: color-mix(in srgb, var(--charge) 10%, var(--surface-sunk)); }
    .hero.running { background: color-mix(in srgb, var(--charge) 20%, var(--surface-sunk)); }
    .hero.idle { border-left-color: var(--line-strong); background: var(--surface-sunk); color: var(--ink-soft); }
    .figures { display: grid; grid-template-columns: minmax(0, 1.5fr) minmax(0, 1fr) minmax(0, 1fr); gap: 0.75rem; }
    .cap { display: block; font-size: var(--step--1); color: var(--muted); }
    .big { font-size: 1.3rem; font-weight: 700; white-space: nowrap; }
    @container (max-width: 27rem) { .big { font-size: 1.1rem; } }
    .hero-note { margin-top: 0.4rem; font-size: var(--step--1); color: var(--ink-soft); }
    .facts { display: grid; gap: 0.35rem; margin: 0; font-size: var(--step--1); }
    .facts div { display: grid; grid-template-columns: 8.5rem 1fr; gap: 0.75rem; }
    dt { color: var(--muted); }
    dd { margin: 0; }
    .buttons { display: flex; flex-wrap: wrap; gap: 0.5rem; }
    .pill.buy { background: color-mix(in srgb, var(--charge) 18%, transparent); color: var(--charge); }
    .message { font-size: var(--step--1); font-weight: 600; color: var(--success); }
    .message.error { color: var(--danger); }
    @media (max-width: 480px) { .facts div { grid-template-columns: 1fr; gap: 0; } .big { font-size: 1.1rem; } }
  `,
})
export class ChargingCard {
  private readonly api = inject(ApiService);
  protected readonly store = inject(DashboardStore);
  private readonly dialog = viewChild.required(ArmDialog);

  private readonly ops = inject(OperationService);
  protected readonly cancelling = signal(false);
  protected readonly busy = computed(() => this.cancelling() || this.ops.running());
  protected readonly message = signal<{ text: string; error: boolean } | null>(null);

  private readonly plan = computed(() => this.store.charging()?.current ?? null);
  protected readonly open = computed(() => this.plan()?.state === 'ARMED' || this.plan()?.state === 'RUNNING');

  protected readonly badge = computed(() => {
    const state = this.plan()?.state;
    if (state === 'RUNNING') return { text: 'Nabíjí', cls: 'buy' };
    if (state === 'ARMED') return { text: 'Naplánováno', cls: 'active' };
    if (state === 'DONE') return { text: 'Hotovo', cls: 'ok' };
    return { text: 'Nenaplánováno', cls: '' };
  });

  protected readonly figures = computed(() => {
    const plan = this.plan();
    if (!plan || !this.open()) return null;
    const running = plan.state === 'RUNNING';
    const minutes = Math.round((Date.parse(running ? plan.end : plan.start) - this.store.refTime()) / 60_000);
    const relative = minutes <= 0 ? 'teď' : minutes < 60 ? `za ${minutes} min` : `za ${Math.floor(minutes / 60)} h ${minutes % 60} min`;
    return {
      running,
      window: `${time(plan.start)}–${time(plan.end)}`,
      power: power(plan.power),
      cost: plan.expectedCost != null ? money(plan.expectedCost) : plan.averagePrice != null ? `${num2(plan.averagePrice)} Kč/kWh` : '–',
      note: `${running ? 'Končí' : 'Začíná'} ${relative}.`,
    };
  });

  protected readonly idleText = computed(() => {
    const plan = this.plan();
    if (plan) return `Poslední okno ${time(plan.start)}–${time(plan.end)}: ${STATE_LABEL[plan.state] ?? plan.state}.`;
    return 'Žádný nákup není naplánovaný. Okno pro levnou energii naplánuješ ručně, nejlevnější ti dialog najde sám.';
  });

  protected readonly target = computed(() => {
    const plan = this.plan();
    if (!plan) return '–';
    return plan.targetSoc ? `${plan.targetSoc} % (pak okno skončí)` : 'do konce okna';
  });

  protected readonly reason = computed(() => this.plan()?.reason ?? '–');

  protected readonly remoteText = computed(() =>
    this.store.charging()?.cloudAvailable
      ? 'přes SolaX Cloud – střídač relaci ukončí sám'
      : 'cloud nedostupný – náhradní režim MANUAL přes Modbus, ukončí ho aplikace',
  );

  protected openDialog(replacing: boolean): void {
    const plan = this.plan();
    this.dialog().open(replacing, plan?.power ?? this.store.charging()?.defaultPower, plan?.targetSoc ?? null);
  }

  protected async cancel(): Promise<void> {
    this.cancelling.set(true);
    try {
      const done = await this.ops.run('Zrušení nákupu', () => this.api.cancelCharging());
      const text = done?.message ? `${done.message[0].toUpperCase()}${done.message.slice(1)}.` : 'Nákup zrušen.';
      this.message.set({ text, error: !!done && done.state !== 'DONE' });
    } catch (e) {
      this.message.set({ text: (e as Error).message, error: true });
    } finally {
      this.cancelling.set(false);
    }
  }
}
