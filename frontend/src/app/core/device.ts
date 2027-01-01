import { HttpInterceptorFn } from '@angular/common/http';
import { inject, Injectable, signal } from '@angular/core';

const NAME_KEY = 'solax.deviceName';
const SKIPPED_KEY = 'solax.deviceNameSkipped';
/** The server keeps no more than this. */
export const MAX_DEVICE_NAME = 40;

/**
 * What this browser is called, so the activity log says which device an action came from.
 * Kept in the browser only; there is no login, so it names the device, it does not prove who.
 */
@Injectable({ providedIn: 'root' })
export class DeviceService {
  readonly name = signal<string | null>(read(localStorage, NAME_KEY));

  /** Not named yet, and not put off for this visit. */
  shouldAsk(): boolean {
    return !this.name() && !read(sessionStorage, SKIPPED_KEY);
  }

  /** Saves the name; an empty one forgets it. */
  save(name: string): void {
    const clean = name.replace(/\s+/g, ' ').trim().slice(0, MAX_DEVICE_NAME);
    try {
      if (clean) localStorage.setItem(NAME_KEY, clean);
      else localStorage.removeItem(NAME_KEY);
    } catch {
      // storage refused (private mode) - the name lasts until the page closes
    }
    this.name.set(clean || null);
  }

  /** Asked again on the next visit. */
  skip(): void {
    try {
      sessionStorage.setItem(SKIPPED_KEY, '1');
    } catch {
      // nothing to remember it in
    }
  }
}

/** A name to start from, after the system the browser runs on. */
export function suggestDeviceName(userAgent: string): string {
  if (/Android/.test(userAgent)) return /Mobile/.test(userAgent) ? 'Telefon (Android)' : 'Tablet (Android)';
  if (/iPhone/.test(userAgent)) return 'iPhone';
  if (/iPad/.test(userAgent)) return 'iPad';
  if (/Windows/.test(userAgent)) return 'PC (Windows)';
  if (/Macintosh|Mac OS X/.test(userAgent)) return 'Mac';
  if (/Linux/.test(userAgent)) return 'Počítač (Linux)';
  return 'Počítač';
}

/** Sends the device name with every API request; URL-encoded, a header carries ASCII only. */
export const deviceInterceptor: HttpInterceptorFn = (req, next) => {
  const name = inject(DeviceService).name();
  if (!name || !req.url.startsWith('/api')) return next(req);
  return next(req.clone({ setHeaders: { 'X-Device-Name': encodeURIComponent(name) } }));
};

function read(storage: Storage, key: string): string | null {
  try {
    return storage.getItem(key);
  } catch {
    return null;
  }
}
