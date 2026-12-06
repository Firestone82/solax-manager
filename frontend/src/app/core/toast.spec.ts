import { TestBed } from '@angular/core/testing';
import { ToastService } from './toast';

describe('ToastService', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('shows the newest on top and lets a toast go after a while, an error later', () => {
    const toasts = TestBed.inject(ToastService);
    toasts.success('Prodej naplánován na 18:00–19:00.');
    toasts.error('Cloud odmítl příkaz.');

    expect(toasts.toasts().map((t) => t.kind)).toEqual(['error', 'success']);

    vi.advanceTimersByTime(5000);
    expect(toasts.toasts().map((t) => t.text)).toEqual(['Cloud odmítl příkaz.']);

    vi.advanceTimersByTime(5000);
    expect(toasts.toasts()).toEqual([]);
  });

  it('keeps at most four', () => {
    const toasts = TestBed.inject(ToastService);
    for (let i = 1; i <= 6; i++) toasts.info(`zpráva ${i}`);
    expect(toasts.toasts().map((t) => t.text)).toEqual(['zpráva 6', 'zpráva 5', 'zpráva 4', 'zpráva 3']);
  });
});
