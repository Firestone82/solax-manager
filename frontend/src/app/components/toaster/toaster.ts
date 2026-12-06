import { Component, inject } from '@angular/core';
import { ToastService } from '../../core/toast';

/** Where the toasts appear: bottom right, above the page. */
@Component({
  selector: 'app-toaster',
  template: `
    <div class="stack" aria-live="polite">
      @for (t of toasts.toasts(); track t.id) {
        <div class="toast" [class]="'toast ' + t.kind" [attr.role]="t.kind === 'error' ? 'alert' : 'status'">
          <span class="icon" aria-hidden="true">
            @switch (t.kind) {
              @case ('success') { <svg viewBox="0 0 16 16"><path d="M3 8.5l3.2 3L13 4.5" /></svg> }
              @case ('error') { <svg viewBox="0 0 16 16"><path d="M8 4v5M8 11.5v.5" /></svg> }
              @default { <svg viewBox="0 0 16 16"><path d="M8 7v5M8 4.5v.5" /></svg> }
            }
          </span>
          <span class="text">{{ t.text }}</span>
          <button type="button" class="close" aria-label="Zavřít oznámení" (click)="toasts.dismiss(t.id)">×</button>
        </div>
      }
    </div>
  `,
  styles: `
    .stack { position: fixed; z-index: 1200; right: 1rem; bottom: 1rem; display: grid; gap: 0.5rem; width: min(24rem, calc(100vw - 2rem)); }
    .toast { display: grid; grid-template-columns: auto 1fr auto; gap: 0.6rem; align-items: start; padding: 0.7rem 0.6rem 0.7rem 0.85rem;
      border-radius: var(--radius-control); background: var(--surface); color: var(--ink); border: 1px solid var(--line);
      border-left: 4px solid var(--accent); box-shadow: var(--shadow); font-size: var(--step--1); animation: in 160ms ease-out; }
    .toast.success { border-left-color: var(--success); }
    .toast.error { border-left-color: var(--danger); }
    .icon { display: grid; place-items: center; width: 1.25rem; height: 1.25rem; border-radius: 50%; color: #fff; background: var(--accent); margin-top: 0.05rem; }
    .toast.success .icon { background: var(--success); }
    .toast.error .icon { background: var(--danger); }
    .icon svg { width: 0.8rem; height: 0.8rem; fill: none; stroke: currentColor; stroke-width: 2.4; stroke-linecap: round; stroke-linejoin: round; }
    .text { line-height: 1.4; }
    .close { border: 0; background: none; color: var(--muted); font-size: 1.15rem; line-height: 1; padding: 0 0.2rem; cursor: pointer; }
    @keyframes in { from { opacity: 0; transform: translateY(0.5rem); } }
    @media (prefers-reduced-motion: reduce) { .toast { animation: none; } }
  `,
})
export class Toaster {
  protected readonly toasts = inject(ToastService);
}
