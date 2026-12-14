import { computed, inject, Injectable, signal } from '@angular/core';
import { anomalyKey, parseSeen, unseenAnomalies } from './anomalies';
import { ApiService } from './api.service';
import { addDays, setZone, today } from './format';
import { ActionEntry, AppConfig, ChargingState, Overview, Plan, Prices, SellingState, Timeline, Weather } from './models';

/**
 * Everything the overview page shows. The present - the inverter, selling, buying - is always
 * live and refreshed every `refreshSeconds` (from the server's configuration); for a few
 * minutes after a change made from the dashboard every {@link FAST_SECONDS} seconds, so its
 * effect shows up quickly. The charts can
 * look at another day: the spot prices and the weather each on their own, the work mode,
 * the planned actions and the activity together.
 */
/** Refresh period after a change made from the dashboard, seconds. */
export const FAST_SECONDS = 15;
/** How long the faster refresh lasts after the last change, minutes. */
export const FAST_MINUTES = 3;

@Injectable({ providedIn: 'root' })
export class DashboardStore {
  private readonly api = inject(ApiService);

  readonly config = signal<AppConfig | null>(null);
  readonly overview = signal<Overview | null>(null);
  readonly selling = signal<SellingState | null>(null);
  readonly charging = signal<ChargingState | null>(null);
  readonly error = signal<string | null>(null);
  readonly lastUpdate = signal<Date | null>(null);

  /** Today's date, kept current so that "today" follows midnight. */
  readonly currentDay = signal<string>(today());

  readonly priceDay = signal<string>(today());
  readonly prices = signal<Prices | null>(null);
  readonly pricesLoading = signal(true);

  readonly weatherDay = signal<string>(today());
  /** The day picked and the one after, so "from now" can look 24 hours ahead. */
  readonly weather = signal<Weather | null>(null);
  readonly weatherLoading = signal(true);

  /** The day of the work mode chart, the planned actions and the activity. */
  readonly bottomDay = signal<string>(today());
  readonly timeline = signal<Timeline | null>(null);
  readonly plan = signal<Plan | null>(null);
  readonly actions = signal<ActionEntry[]>([]);
  readonly bottomLoading = signal(true);

  /** "Now" for the charts' markers. */
  readonly refTime = signal<number>(Date.now());

  readonly onlyChanges = signal<boolean>(stored('actions.onlyChanges', 'true') === 'true');
  readonly actionLimit = signal<number>(Number(stored('actions.limit', '20')));

  /** Anomalies seen on the statistics page on this device, by {@link anomalyKey}. */
  private readonly seenAnomalies = signal<ReadonlySet<string>>(parseSeen(stored('anomalies.seen', '[]')));
  /** The last week's odd behaviour of the battery not seen yet - counted on the statistics tab. */
  readonly unseenAnomalies = computed(() => unseenAnomalies(this.overview()?.anomalies ?? [], this.seenAnomalies()));

  readonly controllable = computed(() => this.config()?.allowControl ?? false);
  /** The earliest day anything was recorded. */
  readonly historyFrom = computed(() => this.config()?.historyFrom ?? this.currentDay());

  /** When the next automatic refresh is due, ms. */
  readonly nextRefreshAt = signal<number | null>(null);
  /** Until when it refreshes every {@link FAST_SECONDS} seconds, ms. */
  readonly fastUntil = signal(0);
  /** Seconds between two automatic refreshes right now. */
  readonly interval = signal(60);

  private timer: ReturnType<typeof setTimeout> | null = null;
  private started = false;
  private readonly requests = { top: 0, prices: 0, weather: 0, bottom: 0 };

  async start(): Promise<void> {
    if (this.started) return;
    this.started = true;

    try {
      const config = await this.api.config();
      setZone(config.zone);
      this.config.set(config);
      const day = today();
      this.currentDay.set(day);
      this.priceDay.set(day);
      this.weatherDay.set(day);
      this.bottomDay.set(day);
    } catch (e) {
      this.error.set((e as Error).message);
    }

    await this.refresh();
    this.schedule();
    // a phone or a background tab throttles the timer - catch up as soon as the page is seen again
    document.addEventListener('visibilitychange', this.onVisible);
  }

  stop(): void {
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
    this.nextRefreshAt.set(null);
    this.started = false;
    document.removeEventListener('visibilitychange', this.onVisible);
  }

  private readonly onVisible = () => {
    if (document.visibilityState === 'visible' && Date.now() - this.refTime() > 15_000) void this.tick();
  };

  /**
   * A change was made from the dashboard: refresh every {@link FAST_SECONDS} seconds for the
   * next {@link FAST_MINUTES} minutes, starting with the next tick, then slow down again.
   */
  boost(): void {
    this.fastUntil.set(Date.now() + FAST_MINUTES * 60_000);
    if (this.started) this.schedule();
  }

  /** The statistics page is open: everything the last week found counts as seen. */
  markAnomaliesSeen(): void {
    const recent = this.overview()?.anomalies;
    if (!recent) return;
    // only the last week's are kept - older ones never come back
    const keys = new Set(recent.map(anomalyKey));
    const seen = this.seenAnomalies();
    if (keys.size === seen.size && [...keys].every((k) => seen.has(k))) return;
    this.seenAnomalies.set(keys);
    remember('anomalies.seen', JSON.stringify([...keys]));
  }

  /** Refreshes at once and starts the wait for the next one anew. */
  refreshNow(): Promise<void> {
    return this.tick();
  }

  /** The automatic refresh, then the next one. */
  private async tick(): Promise<void> {
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
    // the refresh due now is happening - it must not be taken for the next one
    this.nextRefreshAt.set(null);
    try {
      await this.refresh(false);
    } finally {
      if (this.started) this.schedule();
    }
  }

  private schedule(): void {
    if (this.timer) clearTimeout(this.timer);
    const fast = Date.now() < this.fastUntil();
    const seconds = fast ? FAST_SECONDS : Math.max(FAST_SECONDS, this.config()?.refreshSeconds ?? 60);
    // a boost does not postpone a refresh that is already closer (one still ahead, not the one just done)
    const pending = this.nextRefreshAt();
    const closer = fast && pending != null && pending > Date.now() ? pending : Infinity;
    const due = Math.min(Date.now() + seconds * 1000, closer);
    this.interval.set(seconds);
    this.nextRefreshAt.set(due);
    this.timer = setTimeout(() => void this.tick(), Math.max(0, due - Date.now()));
  }

  /**
   * Reloads the present and every chart showing today or later; with `all`, past days too.
   * A chart left on "today" moves on with midnight.
   */
  async refresh(all = true): Promise<void> {
    const before = this.currentDay();
    const now = today();
    if (now !== before) {
      this.currentDay.set(now);
      for (const day of [this.priceDay, this.weatherDay, this.bottomDay]) {
        if (day() === before) day.set(now);
      }
    }
    this.refTime.set(Date.now());

    const jobs: Promise<void>[] = [this.loadTop()];
    if (all || this.priceDay() >= now) jobs.push(this.loadPrices());
    if (all || this.weatherDay() >= now) jobs.push(this.loadWeather());
    if (all || this.bottomDay() >= now) jobs.push(this.loadBottom());
    await Promise.all(jobs);
  }

  async setPriceDay(day: string): Promise<void> {
    this.priceDay.set(this.clamp(day));
    await this.loadPrices();
  }

  async setWeatherDay(day: string): Promise<void> {
    this.weatherDay.set(this.clamp(day));
    await this.loadWeather();
  }

  async setBottomDay(day: string): Promise<void> {
    this.bottomDay.set(this.clamp(day));
    await this.loadBottom();
  }

  async setActionFilter(onlyChanges: boolean, limit: number): Promise<void> {
    this.onlyChanges.set(onlyChanges);
    this.actionLimit.set(limit);
    remember('actions.onlyChanges', String(onlyChanges));
    remember('actions.limit', String(limit));
    try {
      this.actions.set(await this.api.actions(this.bottomDay(), onlyChanges, limit));
    } catch (e) {
      this.error.set((e as Error).message);
    }
  }

  private clamp(day: string): string {
    const latest = addDays(this.currentDay(), 1);
    if (day > latest) return latest;
    if (day < this.historyFrom()) return this.historyFrom();
    return day;
  }

  private async loadTop(): Promise<void> {
    const request = ++this.requests.top;
    try {
      const [overview, selling, charging] = await Promise.all([
        this.api.overview(Date.now() < this.fastUntil() ? FAST_SECONDS : undefined),
        this.api.selling(this.currentDay()),
        this.api.charging(this.currentDay()),
      ]);
      if (request !== this.requests.top) return;
      this.overview.set(overview);
      this.selling.set(selling);
      this.charging.set(charging);
      this.error.set(null);
      this.lastUpdate.set(new Date());
    } catch (e) {
      if (request === this.requests.top) this.error.set((e as Error).message);
    }
  }

  private async loadPrices(): Promise<void> {
    const request = ++this.requests.prices;
    const day = this.priceDay();
    if (this.prices()?.day !== day) this.pricesLoading.set(true);
    try {
      const prices = await this.api.prices(day);
      if (request !== this.requests.prices) return;
      this.prices.set(prices);
    } catch (e) {
      this.error.set((e as Error).message);
    } finally {
      if (request === this.requests.prices) this.pricesLoading.set(false);
    }
  }

  private async loadWeather(): Promise<void> {
    const request = ++this.requests.weather;
    const day = this.weatherDay();
    if (this.weather()?.day !== day) this.weatherLoading.set(true);
    try {
      const weather = await this.api.weather(day, 2);
      if (request !== this.requests.weather) return;
      this.weather.set(weather);
    } catch (e) {
      this.error.set((e as Error).message);
    } finally {
      if (request === this.requests.weather) this.weatherLoading.set(false);
    }
  }

  private async loadBottom(): Promise<void> {
    const request = ++this.requests.bottom;
    const day = this.bottomDay();
    if (this.timeline()?.day !== day) this.bottomLoading.set(true);
    try {
      const [timeline, plan, actions] = await Promise.all([
        this.api.timeline(day),
        this.api.plan(day),
        this.api.actions(day, this.onlyChanges(), this.actionLimit()),
      ]);
      if (request !== this.requests.bottom) return;
      this.timeline.set(timeline);
      this.plan.set(plan);
      this.actions.set(actions);
    } catch (e) {
      this.error.set((e as Error).message);
    } finally {
      if (request === this.requests.bottom) this.bottomLoading.set(false);
    }
  }
}

export function stored(key: string, fallback: string): string {
  try {
    return localStorage.getItem('solax.' + key) ?? fallback;
  } catch {
    return fallback;
  }
}

export function remember(key: string, value: string): void {
  try {
    localStorage.setItem('solax.' + key, value);
  } catch {
    // storage unavailable - the choice just is not remembered
  }
}
