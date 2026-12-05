import { Component, computed, inject, signal, viewChild } from '@angular/core';
import { ApiService } from '../../core/api.service';
import { DashboardStore } from '../../core/dashboard.store';
import { OperationService } from '../../core/operations';
import { money, num2, power, time } from '../../core/format';
import { ArmDialog } from '../arm-dialog/arm-dialog';

/** The selling window: what is planned, why, and the controls to start, replace or stop it. */
@Component({
  selector: 'app-selling-card',
  imports: [ArmDialog],
  template: `
    <header class="card-head">
      <h2>Prodej do sítě</h2>
      <span class="pill" [class]="'pill ' + badge().cls">{{ badge().text }}</span>
    </header>

    @if (figures(); as f) {
      <div class="hero" [class.running]="f.running">
        <div class="figures">
          <div><span class="cap">Okno</span><span class="big">{{ f.window }}</span></div>
          <div><span class="cap">Výkon</span><span class="big">{{ f.power }}</span></div>
          <div><span class="cap">Odhad</span><span class="big">{{ f.revenue }}</span></div>
        </div>
        <p class="hero-note">{{ f.note }}</p>
      </div>
    } @else {
      <div class="hero idle"><p>{{ idleText() }}</p></div>
    }

    <dl class="facts">
      <div><dt>Prodává do</dt><dd>{{ stopText() }}</dd></div>
      <div><dt>Důvod</dt><dd>{{ reason() }}</dd></div>
      <div><dt>Další plánování</dt><dd>{{ nextPlanning() }}</dd></div>
      <div><dt>Dálkové řízení</dt><dd>{{ remoteText() }}</dd></div>
    </dl>

    <div class="spacer"></div>
    <div class="buttons">
        @if (open()) {
          <button type="button" class="btn danger" [class.loading]="pending() === 'cancel'" [disabled]="!store.controllable() || busy()" (click)="cancel()">Zrušit plán</button>
          <button type="button" class="btn" [disabled]="!store.controllable()" (click)="dialog().open(true, plan()?.dischargePower ?? store.selling()?.dischargePower, null, plan()?.stopSoc)">Přeplánovat okno</button>
        } @else {
          <button type="button" class="btn primary" [disabled]="!store.controllable()" (click)="dialog().open(false, store.selling()?.dischargePower)">Naplánovat okno</button>
        }
        <button type="button" class="btn" [class.loading]="pending() === 'replan'" [disabled]="!store.controllable() || busy()" (click)="replan()">Naplánovat znovu automaticky</button>
    </div>
    @if (message(); as m) {
      <p class="message" [class.error]="m.error" role="status">{{ m.text }}</p>
    }

    <app-arm-dialog kind="sell" (armed)="message.set({ text: $event, error: false })" />
  `,
  styles: `
    :host { display: flex; flex-direction: column; gap: 0.9rem; height: 100%; container-type: inline-size; }
    .spacer { flex: 1; margin-top: -0.9rem; }
    .hero { padding: 0.9rem 1rem; border-radius: var(--radius-control); border-left: 4px solid var(--accent);
      background: color-mix(in srgb, var(--accent-soft) 45%, var(--surface-sunk)); }
    .hero.running { border-left-color: var(--sell); background: color-mix(in srgb, var(--sell-soft) 45%, var(--surface-sunk)); }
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
    .message { font-size: var(--step--1); font-weight: 600; color: var(--success); }
    .message.error { color: var(--danger); }
    @media (max-width: 480px) { .facts div { grid-template-columns: 1fr; gap: 0; } .big { font-size: 1.1rem; } }
  `,
})
export class SellingCard {
  private readonly api = inject(ApiService);
  protected readonly store = inject(DashboardStore);
  protected readonly dialog = viewChild.required(ArmDialog);

  private readonly ops = inject(OperationService);
  protected readonly pending = signal<string | null>(null);
  protected readonly busy = computed(() => this.pending() !== null || this.ops.running());
  protected readonly message = signal<{ text: string; error: boolean } | null>(null);

  protected readonly plan = computed(() => this.store.selling()?.current ?? null);
  protected readonly open = computed(() => this.plan()?.state === 'ARMED' || this.plan()?.state === 'RUNNING');

  protected readonly badge = computed(() => {
    const s = this.store.selling();
    if (!s?.enabled) return { text: 'Vypnuto', cls: '' };
    if (this.plan()?.state === 'RUNNING') return { text: 'Prodává', cls: 'sell' };
    if (this.plan()?.state === 'ARMED') return { text: 'Naplánováno', cls: 'active' };
    if (this.plan()?.state === 'DONE') return { text: 'Hotovo', cls: 'ok' };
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
      power: power(plan.dischargePower),
      revenue: plan.expectedRevenue != null ? money(plan.expectedRevenue) : plan.averagePrice != null ? `${num2(plan.averagePrice)} Kč/kWh` : '–',
      note: `${running ? 'Končí' : 'Začíná'} ${relative}. ${plan.manual ? 'Ruční okno.' : 'Naplánováno automaticky.'}`,
    };
  });

  protected readonly idleText = computed(() => {
    const s = this.store.selling();
    if (!s?.enabled) return 'Modul prodeje je vypnutý. Ruční okno jde naplánovat i tak.';
    const plan = this.plan();
    if (plan?.state === 'DONE') return `Dnešní prodej ${time(plan.start)}–${time(plan.end)} je hotový.`;
    return 'Žádné okno není naplánované. Automatický plán vzniká po zveřejnění cen.';
  });

  protected readonly reason = computed(() => this.plan()?.reason ?? '–');
  protected readonly stopText = computed(() => {
    const reserve = this.store.selling()?.reserve ?? 40;
    const stop = this.plan()?.stopSoc;
    return stop ? `${stop} % (rezerva ${reserve} %)` : `rezerva ${reserve} %`;
  });
  protected readonly nextPlanning = computed(() => {
    const at = this.store.selling()?.nextPlanning;
    if (!at) return '–';
    const tomorrow = new Date(at).getDate() !== new Date().getDate();
    return `${tomorrow ? 'zítra ' : 'dnes '}${time(at)}`;
  });
  protected readonly remoteText = computed(() =>
    this.store.selling()?.cloudAvailable
      ? 'přes SolaX Cloud – střídač relaci ukončí sám'
      : 'cloud nedostupný – náhradní režim MANUAL přes Modbus, ukončí ho aplikace',
  );

  protected async cancel(): Promise<void> {
    await this.act('cancel', async () => {
      const done = await this.ops.run('Zrušení prodeje', () => this.api.cancelSelling());
      if (done && done.state !== 'DONE') throw new Error(done.message ?? 'Prodej se nepodařilo zrušit.');
      return done?.message ? `${done.message[0].toUpperCase()}${done.message.slice(1)}.` : 'Plán prodeje zrušen.';
    });
  }

  protected async replan(): Promise<void> {
    await this.act('replan', async () => {
      const plan = await this.api.replanSelling();
      return plan.state === 'REJECTED' ? `Nové okno nevzniklo: ${plan.reason}.` : `Naplánováno ${time(plan.start)}–${time(plan.end)}.`;
    });
  }

  private async act(key: string, action: () => Promise<string>): Promise<void> {
    this.pending.set(key);
    try {
      this.message.set({ text: await action(), error: false });
      await this.store.refresh();
    } catch (e) {
      this.message.set({ text: (e as Error).message, error: true });
    } finally {
      this.pending.set(null);
    }
  }
}
