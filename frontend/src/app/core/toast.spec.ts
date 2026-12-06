import { TestBed } from '@angular/core/testing';
import { ToastService } from './toast';

describe('ToastService', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('shows the newest on top and lets a toast go after a while, an error later', () => {
    const toasts = TestBed.inject(ToastService);
    toasts.success('Prodej naplánován', 'okno 18:00–19:00');
    toasts.error('Trvalý režim se nepodařilo', 'cloud odmítl');

    expect(toasts.toasts().map((t) => t.kind)).toEqual(['error', 'success']);
    // the message reads as a sentence
    expect(toasts.toasts()[1].message).toBe('Okno 18:00–19:00.');

    vi.advanceTimersByTime(5000);
    expect(toasts.toasts().map((t) => t.title)).toEqual(['Trvalý režim se nepodařilo']);

    vi.advanceTimersByTime(5000);
    expect(toasts.toasts()).toEqual([]);
  });

  it('keeps at most four', () => {
    const toasts = TestBed.inject(ToastService);
    for (let i = 1; i <= 6; i++) toasts.info(`zpráva ${i}`);
    expect(toasts.toasts().map((t) => t.title)).toEqual(['zpráva 6', 'zpráva 5', 'zpráva 4', 'zpráva 3']);
  });
});
