import { Injectable, signal } from '@angular/core';
import { remember, stored } from './dashboard.store';

export type Theme = 'light' | 'dark';

/**
 * Light or dark. Until one is picked the system's setting applies; the pick is remembered and
 * applied before the first paint by a line in index.html.
 */
@Injectable({ providedIn: 'root' })
export class ThemeService {
  readonly theme = signal<Theme>(this.initial());

  toggle(): void {
    this.set(this.theme() === 'dark' ? 'light' : 'dark');
  }

  set(theme: Theme): void {
    this.theme.set(theme);
    remember('theme', theme);
    document.documentElement.dataset['theme'] = theme;
  }

  private initial(): Theme {
    const picked = stored('theme', '');
    if (picked === 'light' || picked === 'dark') return picked;
    try {
      return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
    } catch {
      return 'light';
    }
  }
}
