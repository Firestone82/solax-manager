import { NgTemplateOutlet } from '@angular/common';
import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { ApiService } from '../../core/api.service';
import { DashboardStore } from '../../core/dashboard.store';
import { ToastService } from '../../core/toast';
import { time } from '../../core/format';
import { ControlInfo, Fact, InfoTable, ModuleInfo } from '../../core/models';

/**
 * The automation modules - what each does, its values as boxes, its schedules and rules as
 * tables, today's plan - and how the inverter is driven.
 */
@Component({
  selector: 'app-modules-page',
  template: `
    <header class="intro">
      <h1>Automatizace</h1>
      <p class="muted">
        Každý modul jde vypnout zvlášť; vypnutí platí i po restartu, dokud ho zase nezapneš.
        Hodnoty se mění v souboru application.yml.
      </p>
    </header>

    @if (error(); as e) {
      <p class="error" role="alert">{{ e }}</p>
    }

    @if (control(); as c) {
      <article class="panel module system">
        <header class="head">
          <h2>Řízení střídače</h2>
          <p class="description">Jak se příkazy dostanou do střídače a jaké pojistky platí.</p>
        </header>
        <ng-container *ngTemplateOutlet="body; context: { facts: c.facts, tables: c.tables }" />
      </article>
    }

    @if (!modules().length && !error()) {
      <div class="grid" aria-busy="true" aria-label="Načítám moduly">
        @for (i of [1, 2, 3, 4]; track i) {
          <div class="skeleton module-skeleton"></div>
        }
      </div>
    }

    <div class="grid">
      @for (m of modules(); track m.id) {
        <article class="panel module" [class]="'panel module ' + m.id" [class.off]="!m.enabled">
          <header class="head">
            <h2>{{ m.name }}</h2>
            <label class="switch">
              <input type="checkbox" role="switch" [checked]="m.enabled" [disabled]="!allowed() || busy() === m.id"
                     (change)="toggle(m, $any($event.target).checked)">
              <span class="pill" [class.ok]="m.enabled">{{ m.enabled ? 'Zapnuto' : 'Vypnuto' }}</span>
            </label>
            <p class="description">{{ m.description }}</p>
          </header>

          <ng-container *ngTemplateOutlet="body; context: { facts: m.facts, tables: m.tables }" />

          @if (m.today.length) {
            <section class="table">
              <h3>Dnes</h3>
              <div class="scroll">
                <table>
                  <thead><tr><th>Čas</th><th>Akce</th><th>Podrobnosti</th></tr></thead>
                  <tbody>
                    @for (p of m.today; track $index) {
                      <tr [class.past]="isPast(p.until ?? p.at)">
                        <td class="nowrap">{{ time(p.at) }}@if (p.until) {–{{ time(p.until) }}}</td>
                        <td>{{ p.title }}</td>
                        <td class="muted">{{ p.detail }}</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            </section>
          }
        </article>
      }
    </div>

    <ng-template #body let-facts="facts" let-tables="tables">
      <div class="facts">
        @for (f of asFacts(facts); track f.label) {
          <div class="fact" [class.wide]="width(f.value) === 'wide'" [class.full]="width(f.value) === 'full'">
            <span class="label">{{ f.label }}</span>
            <span class="value">{{ f.value }}</span>
          </div>
        }
      </div>
      @for (t of asTables(tables); track t.title) {
        <section class="table">
          <h3>{{ t.title }}</h3>
          @if (t.rows.length) {
            <div class="scroll">
              <table>
                <thead><tr>@for (c of t.columns; track c) {<th>{{ c }}</th>}</tr></thead>
                <tbody>
                  @for (r of t.rows; track $index) {
                    <tr>@for (cell of r; track $index) {<td>{{ cell }}</td>}</tr>
                  }
                </tbody>
              </table>
            </div>
          }
          @if (t.note) {
            <p class="note">{{ t.note }}</p>
          }
        </section>
      }
    </ng-template>
  `,
  imports: [NgTemplateOutlet],
  styles: `
    :host { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--gap); }
    h1 { font-size: var(--step-2); margin-bottom: 0.3rem; }
    .error { color: var(--danger); font-weight: 600; }
    .grid { columns: 2 32rem; column-gap: var(--gap); }
    .grid > .module { break-inside: avoid; margin-bottom: var(--gap); }
    .module-skeleton { height: 22rem; margin-bottom: var(--gap); break-inside: avoid; border-radius: var(--radius-panel); }
    .module { display: grid; gap: 1rem; border-top: 4px solid var(--line-strong); }
    .module.battery { border-top-color: var(--success); }
    .module.weather { border-top-color: var(--warning); }
    .module.selling { border-top-color: var(--sell); }
    .module.export { border-top-color: var(--danger); }
    .module.system { border-top-color: var(--accent); }
    .module.off { opacity: 0.65; }
    /* name on the left, switch on the right, the description below across the whole card */
    .head { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: center; column-gap: 1rem; }
    .head .description { grid-column: 1 / -1; }
    h2 { font-size: var(--step-1); }
    .description { margin-top: 0.25rem; color: var(--ink-soft); font-size: var(--step--1); }
    .switch { display: flex; flex-direction: row; align-items: center; gap: 0.5rem; cursor: pointer; flex-shrink: 0; }
    .switch input { width: 2.4rem; height: 1.3rem; accent-color: var(--success); cursor: pointer; }
    .facts { display: grid; grid-template-columns: repeat(auto-fill, minmax(9.5rem, 1fr)); gap: 0.5rem; container-type: inline-size; }
    /* a long value gets more room instead of a narrow, tall tile - only where the grid has the columns for it */
    @container (min-width: 20rem) { .fact.wide { grid-column: span 2; } }
    .fact.full { grid-column: 1 / -1; }
    .fact { display: grid; gap: 0.15rem; align-content: start; padding: 0.6rem 0.75rem; border-radius: var(--radius-control); background: var(--surface-sunk); border: 1px solid var(--line); }
    .fact .label { font-size: 0.75rem; color: var(--muted); font-weight: 600; }
    .fact .value { font-size: var(--step-0); font-weight: 700; line-height: 1.3; }
    .table h3 { font-size: var(--step--1); color: var(--ink-soft); margin-bottom: 0.35rem; }
    .scroll { overflow-x: auto; border: 1px solid var(--line); border-radius: var(--radius-control); }
    table { width: 100%; border-collapse: collapse; font-size: var(--step--1); }
    th, td { padding: 0.45rem 0.65rem; text-align: left; border-bottom: 1px solid var(--line); vertical-align: top; }
    thead th { background: var(--surface-sunk); color: var(--muted); font-weight: 600; white-space: nowrap; }
    tbody tr:last-child td { border-bottom: 0; }
    tr.past td { color: var(--faint); }
    .nowrap { white-space: nowrap; }
    .note { margin-top: 0.35rem; font-size: var(--step--1); color: var(--muted); }
  `,
})
export class ModulesPage implements OnInit {
  /** How much room a fact needs: text that would wrap into a tall tile spans two columns or the whole row. */
  protected width(value: string): 'normal' | 'wide' | 'full' {
    const length = value?.length ?? 0;
    return length > 48 ? 'full' : length > 22 ? 'wide' : 'normal';
  }

  private readonly api = inject(ApiService);
  private readonly store = inject(DashboardStore);
  private readonly toast = inject(ToastService);

  protected readonly modules = signal<ModuleInfo[]>([]);
  protected readonly control = signal<ControlInfo | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly busy = signal<string | null>(null);
  protected readonly allowed = computed(() => this.store.config()?.allowControl ?? false);
  protected readonly time = time;

  async ngOnInit(): Promise<void> {
    try {
      const [modules, control] = await Promise.all([this.api.modules(), this.api.controlInfo()]);
      this.modules.set(modules);
      this.control.set(control);
    } catch (e) {
      this.error.set((e as Error).message);
    }
  }

  protected asFacts(value: unknown): Fact[] {
    return value as Fact[];
  }

  protected asTables(value: unknown): InfoTable[] {
    return value as InfoTable[];
  }

  protected isPast(iso: string): boolean {
    return Date.parse(iso) < Date.now();
  }

  protected async toggle(module: ModuleInfo, enabled: boolean): Promise<void> {
    this.busy.set(module.id);
    try {
      const updated = await this.api.toggleModule(module.id, enabled);
      this.modules.update((list) => list.map((m) => (m.id === updated.id ? updated : m)));
      this.error.set(null);
      this.toast.success(`${updated.name} ${updated.enabled ? 'zapnut' : 'vypnut'}`,
        updated.enabled ? 'Modul znovu rozhoduje podle svých pravidel.' : 'Modul do střídače nezasahuje, dokud ho zase nezapneš.');
    } catch (e) {
      this.toast.error('Modul se nepodařilo přepnout', (e as Error).message);
    } finally {
      this.busy.set(null);
    }
  }
}

