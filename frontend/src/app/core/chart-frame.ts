import { DestroyRef, Directive, ElementRef, inject, InjectionToken, signal } from '@angular/core';

/** What a chart needs to know about the panel around it. */
export interface ChartFrameState {
  /** Height to draw a chart at, given the height it has in the page. */
  height(base: number): number;
}

export const CHART_FRAME = new InjectionToken<ChartFrameState>('chart frame');

/** Room the header, legend and padding of an opened panel take from the screen, px. */
const CHROME = 190;
/** The same in the dialog on a computer, whose padding is part of the 90 % it takes. */
const DIALOG_CHROME = 150;

/**
 * Lets a chart panel open over the whole page: on a computer as a large dialog over the page,
 * on a phone across the whole screen (the browser's full screen where it allows it, so the
 * phone can be turned sideways). The charts inside grow with it.
 *
 * Put it on the panel and an {@link ChartExpand} button into the panel's header.
 */
@Directive({
  selector: '[appChartFrame]',
  exportAs: 'chartFrame',
  providers: [{ provide: CHART_FRAME, useExisting: ChartFrame }],
  host: {
    '[class.chart-open]': 'open()',
    '[class.chart-full]': 'open() && full()',
    '[attr.role]': 'open() ? "dialog" : null',
    '[attr.aria-modal]': 'open() ? "true" : null',
    '(document:keydown.escape)': 'close()',
    '(document:pointerdown)': 'outside($event)',
  },
})
export class ChartFrame implements ChartFrameState {
  private readonly host = inject(ElementRef<HTMLElement>).nativeElement as HTMLElement;

  readonly open = signal(false);
  /** Across the whole screen (a phone), not a dialog. */
  readonly full = signal(false);
  private readonly viewport = signal(typeof window === 'undefined' ? 800 : window.innerHeight);

  constructor() {
    if (typeof window === 'undefined') return;
    const resize = () => this.viewport.set(window.innerHeight);
    const fullscreenChange = () => {
      if (!document.fullscreenElement && this.open() && this.full()) this.close();
    };
    window.addEventListener('resize', resize);
    document.addEventListener('fullscreenchange', fullscreenChange);
    inject(DestroyRef).onDestroy(() => {
      window.removeEventListener('resize', resize);
      document.removeEventListener('fullscreenchange', fullscreenChange);
      if (this.open()) document.body.classList.remove('chart-frame-open');
    });
  }

  height(base: number): number {
    if (!this.open()) return base;
    const room = this.full() ? this.viewport() - CHROME : this.viewport() * 0.9 - DIALOG_CHROME;
    return Math.max(base, Math.round(room));
  }

  /** A click on the dimmed page around the dialog closes it. */
  outside(event: Event): void {
    if (this.open() && !this.full() && event.target instanceof Node && !this.host.contains(event.target)) {
      this.close();
    }
  }

  toggle(): void {
    if (this.open()) this.close();
    else this.show();
  }

  show(): void {
    const phone = typeof window !== 'undefined' && window.matchMedia?.('(max-width: 760px), (pointer: coarse)').matches;
    this.full.set(!!phone);
    this.open.set(true);
    document.body.classList.add('chart-frame-open');

    if (phone && this.host.requestFullscreen) {
      this.host.requestFullscreen()
        .then(() => (screen.orientation as ScreenOrientation & { lock?: (o: string) => Promise<void> })?.lock?.('landscape'))
        .catch(() => undefined);
    }
  }

  close(): void {
    if (!this.open()) return;
    this.open.set(false);
    document.body.classList.remove('chart-frame-open');
    if (document.fullscreenElement === this.host) {
      void document.exitFullscreen().catch(() => undefined);
    }
  }
}
