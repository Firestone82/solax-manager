import { Component, computed, effect, ElementRef, inject, OnDestroy, OnInit, signal, viewChild } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { DeviceDialog } from './components/device-dialog/device-dialog';
import { ProgressDialog } from './components/progress-dialog/progress-dialog';
import { Toaster } from './components/toaster/toaster';
import { newAlerts } from './core/anomalies';
import { DashboardStore } from './core/dashboard.store';
import { DeviceService } from './core/device';
import { clock } from './core/format';
import { ThemeService } from './core/theme';

@Component({
  selector: 'app-root',
  imports: [DeviceDialog, ProgressDialog, Toaster, RouterOutlet, RouterLink, RouterLinkActive],
  styleUrl: './app.scss',
  template: `
    <header class="bar" #bar>
      <div class="bar-inner">
        <a class="brand" routerLink="/" aria-label="Domácí elektrárna – přehled">
          <img src="icon.svg" alt="" width="34" height="34">
          <span>Domácí elektrárna</span>
        </a>

        <nav aria-label="Hlavní navigace">
          <a routerLink="/" routerLinkActive="active" [routerLinkActiveOptions]="{ exact: true }">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 4h7v7H4zM13 4h7v4h-7zM13 10h7v10h-7zM4 13h7v7H4z" /></svg>
            Přehled
          </a>
          <a routerLink="/statistiky" routerLinkActive="active" [title]="alerts()?.title ?? ''">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 20V10M10 20V4M16 20v-7M22 20H2" /></svg>
            Statistiky
            @if (alerts(); as a) {
              <span class="badge" [class.warn]="a.warning">{{ a.count }}<span class="visually-hidden">, {{ a.title }}</span></span>
            }
          </a>
          <a routerLink="/reporty" routerLinkActive="active">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 3h7l5 5v13H7z" /><path d="M14 3v5h5M10 13h6M10 17h6" /></svg>
            Reporty
          </a>
          <a routerLink="/moduly" routerLinkActive="active">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 6h10M18 6h2M4 12h4M12 12h8M4 18h12M20 18h0" /><circle cx="16" cy="6" r="2" /><circle cx="10" cy="12" r="2" /><circle cx="18" cy="18" r="2" /></svg>
            Automatizace
          </a>
        </nav>

        <div class="right">
          @if (status(); as s) {
            <span class="status" [class.down]="s.down" [title]="s.title">
              <i aria-hidden="true"></i><span>{{ s.text }}</span>
            </span>
          }
          @if (countdown(); as c) {
            <button type="button" class="next" [class.fast]="c.fast" (click)="refreshNow()"
                    [title]="(c.fast ? 'Po změně se obnovuje každých ' + c.interval + ' s. ' : 'Obnovuje se každých ' + c.interval + ' s. ') + 'Kliknutím obnovíš hned.'"
                    [attr.aria-label]="'Další obnovení za ' + c.seconds + ' s, kliknutím obnovíš hned'">
              <svg viewBox="0 0 20 20" aria-hidden="true">
                <circle class="track" cx="10" cy="10" r="8" />
                <circle class="done" cx="10" cy="10" r="8" pathLength="100" [attr.stroke-dasharray]="c.progress + ' 100'" />
              </svg>
              <span>{{ c.seconds }} s</span>
            </button>
          }
          <button type="button" class="device" (click)="deviceDialog().open()"
                  [title]="device.name() ? 'Toto zařízení: ' + device.name() + ' – kliknutím přejmenuješ' : 'Pojmenovat toto zařízení'"
                  [attr.aria-label]="device.name() ? 'Zařízení ' + device.name() + ', přejmenovat' : 'Pojmenovat toto zařízení'">
            <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="4" width="13" height="10" rx="1.5" /><path d="M7 18h5M9.5 14v4" /><rect x="17" y="9" width="5" height="11" rx="1.2" /></svg>
            <span>{{ device.name() ?? 'Pojmenovat' }}</span>
          </button>
          <button type="button" class="theme" (click)="theme.toggle()"
                  [attr.aria-label]="theme.theme() === 'dark' ? 'Přepnout na světlý motiv' : 'Přepnout na tmavý motiv'"
                  [title]="theme.theme() === 'dark' ? 'Světlý motiv' : 'Tmavý motiv'">
            @if (theme.theme() === 'dark') {
              <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="4.5" /><path d="M12 2v2.5M12 19.5V22M2 12h2.5M19.5 12H22M4.9 4.9l1.8 1.8M17.3 17.3l1.8 1.8M4.9 19.1l1.8-1.8M17.3 6.7l1.8-1.8" /></svg>
            } @else {
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20 14.5A8.5 8.5 0 0 1 9.5 4a8.5 8.5 0 1 0 10.5 10.5z" /></svg>
            }
          </button>
        </div>
      </div>
    </header>

    <main>
      @if (store.error(); as error) {
        <p class="error-bar" role="alert">{{ error }}</p>
      }
      <router-outlet />
    </main>
    <app-progress-dialog />
    <app-device-dialog />
    <app-toaster />
  `,
})
export class App implements OnInit, OnDestroy {
  protected readonly store = inject(DashboardStore);
  protected readonly theme = inject(ThemeService);
  protected readonly device = inject(DeviceService);
  protected readonly deviceDialog = viewChild.required(DeviceDialog);

  /** An unnamed browser is asked for a name once the dashboard knows changes can be made from it. */
  private readonly askForName = effect(() => {
    if (this.store.config()?.allowControl) {
      this.deviceDialog().askIfUnnamed();
      this.askForName.destroy();
    }
  });

  /** Odd behaviour of the battery not seen yet, shown on the statistics tab. */
  protected readonly alerts = computed(() => {
    const unseen = this.store.unseenAnomalies();
    if (!unseen.length) return null;
    return {
      count: unseen.length,
      warning: unseen[0].severity === 'WARNING',
      title: `${newAlerts(unseen.length)} na neobvyklé chování baterie`,
    };
  });

  /** Whether the dashboard is getting data, and how fresh it is. */
  protected readonly status = computed(() => {
    const updated = this.store.lastUpdate();
    if (this.store.error()) return { text: 'Bez spojení', down: true, title: 'Server neodpovídá' };
    if (!updated) return null;
    return { text: `Živě ${clock(updated.getTime())}`, down: false, title: 'Poslední aktualizace dat' };
  });

  /** Ticks every second for the countdown. */
  private readonly now = signal(Date.now());
  private ticker: ReturnType<typeof setInterval> | null = null;

  /** The bar's height as --bar-height, so headers further down can stick right under it. */
  private readonly bar = viewChild.required<ElementRef<HTMLElement>>('bar');
  private barObserver: ResizeObserver | null = null;

  /** Time to the next automatic refresh, and how much of the wait is behind. */
  protected readonly countdown = computed(() => {
    const next = this.store.nextRefreshAt();
    if (this.store.error() || !this.store.lastUpdate()) return null;
    const interval = this.store.interval();
    const fast = interval < (this.store.config()?.refreshSeconds ?? 60);
    // refreshing right now
    if (next == null) return { seconds: 0, interval, progress: 100, fast };
    // the ticker may lag behind the schedule by up to a second - never show more than the period
    const seconds = Math.min(interval, Math.max(0, Math.ceil((next - this.now()) / 1000)));
    const progress = Math.round(Math.min(100, Math.max(0, (1 - seconds / interval) * 100)));
    return { seconds, interval, progress, fast };
  });

  ngOnInit(): void {
    this.store.start();
    this.ticker = setInterval(() => this.now.set(Date.now()), 1000);
    if (typeof ResizeObserver !== 'undefined') {
      const bar = this.bar().nativeElement;
      this.barObserver = new ResizeObserver(() =>
        document.documentElement.style.setProperty('--bar-height', `${bar.getBoundingClientRect().height}px`));
      this.barObserver.observe(bar);
    }
  }

  ngOnDestroy(): void {
    this.store.stop();
    if (this.ticker) clearInterval(this.ticker);
    this.barObserver?.disconnect();
  }

  protected refreshNow(): void {
    void this.store.refreshNow();
  }
}
