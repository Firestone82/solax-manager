import { DestroyRef, ElementRef, inject, signal } from '@angular/core';

/**
 * Width of the host element in CSS pixels, kept up to date. Charts are drawn in that many
 * user units, so one unit is one pixel and labels keep their size on a phone.
 */
export function hostWidth(fallback = 600) {
  const host = inject(ElementRef<HTMLElement>);
  const width = signal(fallback);

  if (typeof ResizeObserver !== 'undefined') {
    const observer = new ResizeObserver((entries) => {
      const w = Math.round(entries[0]?.contentRect.width ?? 0);
      if (w > 0) width.set(w);
    });
    observer.observe(host.nativeElement);
    inject(DestroyRef).onDestroy(() => observer.disconnect());
  }

  return width;
}
