import { Component, ElementRef, inject, input, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiService } from '../../core/api.service';
import { DashboardStore } from '../../core/dashboard.store';
import { ToastService } from '../../core/toast';
import { getZone, money, num2, time } from '../../core/format';
import { zonedToIso } from '../../core/zoned';

/**
 * Planning a window by hand - selling the battery to the grid, or buying from the grid into
 * the battery: between two times, or starting now for a while.
 */
@Component({
  selector: 'app-arm-dialog',
  imports: [FormsModule],
  template: `
    <dialog #dialog (close)="message.set(null)">
      <form method="dialog" (submit)="$event.preventDefault(); submit()">
        <header>
          <h2>{{ title() }}</h2>
          <button type="button" class="close" aria-label="Zavřít" (click)="close()">×</button>
        </header>

        <div class="segmented" role="group" aria-label="Způsob">
          <button type="button" [class.on]="mode() === 'window'" (click)="mode.set('window')">Mezi časy</button>
          <button type="button" [class.on]="mode() === 'now'" (click)="mode.set('now')">Začít hned</button>
        </div>

        @if (mode() === 'window') {
          <div class="row">
            <label>Od <input type="datetime-local" [(ngModel)]="from" name="from" required></label>
            <label>Do <input type="datetime-local" [(ngModel)]="to" name="to" required></label>
          </div>
        } @else {
          <div class="row">
            <label>{{ kind() === 'sell' ? 'Prodávat' : 'Nabíjet' }}
              <select [(ngModel)]="minutes" name="minutes">
                @for (d of durations; track d.value) {
                  <option [ngValue]="d.value">{{ d.label }}</option>
                }
              </select>
            </label>
          </div>
        }

        <div class="row">
          <label>Výkon (W)
            <input type="number" min="100" [max]="kind() === 'sell' ? 15000 : maxPower()" step="50" [(ngModel)]="power" name="power">
          </label>
          @if (kind() === 'buy') {
            <label>Do nabití (%)
              <input type="number" min="10" max="100" step="5" [(ngModel)]="targetSoc" name="targetSoc" placeholder="do konce okna">
            </label>
          } @else {
            <label>Prodávat do (%)
              <input type="number" [min]="reserve()" max="100" step="5" [(ngModel)]="stopSoc" name="stopSoc"
                     [placeholder]="'rezerva ' + reserve() + ' %'">
            </label>
          }
        </div>

        @if (kind() === 'buy') {
          <div class="suggest">
            <button type="button" class="btn small" [class.loading]="busy() === 'suggest'" [disabled]="!!busy()" (click)="suggest()">Najít nejlevnější okno</button>
            @if (suggestion(); as s) {
              <span>{{ s }}</span>
            }
          </div>
        }

        <p class="hint">{{ hint() }}</p>
        @if (message(); as m) {
          <p class="message" [class.error]="m.error" role="status">{{ m.text }}</p>
        }

        <footer>
          <button type="button" class="btn" (click)="close()">Zrušit</button>
          <button type="submit" class="btn primary" [class.loading]="busy() === 'submit'" [disabled]="!!busy()">{{ replacing() ? 'Přeplánovat' : 'Naplánovat' }}</button>
        </footer>
      </form>
    </dialog>
  `,
  styles: `
    dialog {
      width: min(31rem, calc(100vw - 2rem)); padding: 0; border: 1px solid var(--line);
      border-radius: var(--radius-panel); background: var(--surface); color: var(--ink); box-shadow: var(--shadow);
    }
    dialog::backdrop { background: rgba(15, 23, 42, 0.45); }
    form { display: grid; gap: 1rem; padding: 1.1rem 1.25rem; }
    header { display: flex; justify-content: space-between; align-items: center; }
    h2 { font-size: var(--step-1); }
    .close { border: 0; background: none; font-size: 1.5rem; cursor: pointer; color: var(--muted); }
    .row { display: grid; grid-template-columns: repeat(auto-fit, minmax(11rem, 1fr)); gap: 0.75rem; }
    input[type='datetime-local'] { min-height: 2.5rem; padding: 0.35rem 0.6rem; border: 1px solid var(--line); border-radius: var(--radius-control); background: var(--surface-sunk); }
    .suggest { display: flex; flex-wrap: wrap; align-items: center; gap: 0.6rem; font-size: var(--step--1); color: var(--ink-soft); }
    .hint { font-size: var(--step--1); color: var(--muted); }
    .message { font-size: var(--step--1); font-weight: 600; color: var(--success); }
    .message.error { color: var(--danger); }
    footer { display: flex; justify-content: flex-end; gap: 0.5rem; }
  `,
})
export class ArmDialog {
  private readonly api = inject(ApiService);
  private readonly toast = inject(ToastService);
  protected readonly store = inject(DashboardStore);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  /** sell = battery to the grid, buy = grid into the battery */
  readonly kind = input<'sell' | 'buy'>('sell');

  protected readonly mode = signal<'window' | 'now'>('window');
  protected readonly replacing = signal(false);
  /** The action running now: finding a window or saving the plan. */
  protected readonly busy = signal<'suggest' | 'submit' | null>(null);
  protected readonly message = signal<{ text: string; error: boolean } | null>(null);
  protected readonly suggestion = signal<string | null>(null);

  protected readonly durations = [
    { value: 30, label: '30 min' }, { value: 45, label: '45 min' }, { value: 60, label: '1 h' },
    { value: 90, label: '1 h 30 min' }, { value: 120, label: '2 h' }, { value: 180, label: '3 h' }, { value: 240, label: '4 h' },
  ];

  protected from = '';
  protected to = '';
  protected minutes = 60;
  protected power = 4600;
  protected targetSoc: number | null = null;
  /** Sell down to this charge; empty = the reserve. */
  protected stopSoc: number | null = null;

  protected reserve(): number {
    return this.store.selling()?.reserve ?? this.store.config()?.reserveSoc ?? 40;
  }

  protected title(): string {
    if (this.kind() === 'buy') return this.replacing() ? 'Přeplánovat nákup ze sítě' : 'Naplánovat nákup ze sítě';
    return this.replacing() ? 'Přeplánovat okno prodeje' : 'Naplánovat okno prodeje';
  }

  protected hint(): string {
    if (this.kind() === 'buy') {
      return 'Baterie se nabíjí ze sítě dálkovým řízením. S cílem nabití okno skončí dřív, jakmile ho baterie dosáhne. '
        + 'Okno se nesmí překrývat s prodejem.';
    }
    return `Baterie se vybíjí dálkovým řízením do zvoleného nabití, nejníž do rezervy ${this.reserve()} %. `
      + 'Ruční okno nahradí naplánované a nečeká na minimální nabití.';
  }

  protected maxPower(): number {
    return this.store.charging()?.maxPower ?? 10000;
  }

  open(replacing: boolean, power?: number, targetSoc?: number | null, stopSoc?: number | null): void {
    this.replacing.set(replacing);
    this.suggestion.set(null);
    const next = new Date();
    next.setMinutes(0, 0, 0);
    next.setHours(next.getHours() + 1);
    this.from = localInput(next);
    this.to = localInput(new Date(next.getTime() + 3_600_000));
    if (power) this.power = power;
    this.targetSoc = targetSoc ?? (this.kind() === 'buy' ? 90 : null);
    this.stopSoc = stopSoc ?? null;
    this.dialog().nativeElement.showModal();
  }

  protected close(): void {
    this.dialog().nativeElement.close();
  }

  /** Fills in the cheapest window still ahead that charges the battery to the target. */
  protected async suggest(): Promise<void> {
    const target = this.targetSoc ?? 90;
    this.busy.set('suggest');
    try {
      const s = await this.api.suggestCharging(target, this.power);
      if (!s) {
        this.suggestion.set('Žádné okno – baterie už má dost, nebo ještě nejsou ceny.');
        return;
      }
      this.mode.set('window');
      this.targetSoc = target;
      this.from = localInput(new Date(s.start));
      this.to = localInput(new Date(s.end));
      this.suggestion.set(`${time(s.start)}–${time(s.end)}, ${num2(s.kwh)} kWh, průměr ${num2(s.averagePrice)} Kč/kWh, asi ${money(s.cost)}`);
    } catch (e) {
      this.message.set({ text: (e as Error).message, error: true });
    } finally {
      this.busy.set(null);
    }
  }

  protected async submit(): Promise<void> {
    this.busy.set('submit');
    try {
      const now = this.mode() === 'now';
      const times = now ? { startNow: true, durationMinutes: this.minutes } : { start: toIso(this.from), end: toIso(this.to) };
      const plan = this.kind() === 'buy'
        ? await this.api.armCharging({ ...times, power: this.power, targetSoc: this.targetSoc || null })
        : await this.api.armSelling({ ...times, power: this.power, stopSoc: this.stopSoc || null });
      this.toast.success(`${this.kind() === 'buy' ? 'Nákup' : 'Prodej'} naplánován na ${time(plan.start)}–${time(plan.end)}.`);
      this.close();
      this.store.boost();
      await this.store.refresh();
    } catch (e) {
      this.message.set({ text: (e as Error).message, error: true });
    } finally {
      this.busy.set(null);
    }
  }
}

function localInput(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/** A datetime-local value, read as wall clock time of the installation. */
function toIso(value: string): string {
  const [day, hhmm] = value.split('T');
  return zonedToIso(day, hhmm.slice(0, 5), getZone());
}
