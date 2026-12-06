import { Component, inject } from '@angular/core';
import { ToastService } from '../../core/toast';

/** Where the toasts appear: at the top - on the right under the bar on a computer, across the width on a phone. */
@Component({
  selector: 'app-toaster',
  template: `
    <div class="stack" aria-live="polite">
      @for (t of toasts.toasts(); track t.id) {
        <div class="toast" [class]="'toast ' + t.kind" [attr.role]="t.kind === 'error' || t.kind === 'warning' ? 'alert' : 'status'">
          <div class="head">
            <span class="icon" aria-hidden="true">
              @switch (t.kind) {
                @case ('success') { <svg viewBox="0 0 16 16"><path d="M3.5 8.5l3 3 6-7" /></svg> }
                @case ('error') { <svg viewBox="0 0 16 16"><path d="M5 5l6 6M11 5l-6 6" /></svg> }
                @case ('warning') { <svg viewBox="0 0 16 16"><path d="M8 4v5M8 11.5v.5" /></svg> }
                @default { <svg viewBox="0 0 16 16"><path d="M8 7.5v4.5M8 4.5v.5" /></svg> }
              }
            </span>
            <strong class="title">{{ t.title }}</strong>
            <button type="button" class="close" aria-label="Zavřít oznámení" (click)="toasts.dismiss(t.id)">×</button>
          </div>
          @if (t.message) {
            <p class="message">{{ t.message }}</p>
          }
        </div>
      }
    </div>
  `,
  styles: `
    .stack { position: fixed; z-index: 1200; top: 4.6rem; right: 1rem; display: grid; gap: 0.6rem;
      width: min(25rem, calc(100vw - 2rem)); pointer-events: none; }
    .toast { --tone: var(--accent); pointer-events: auto; border-radius: var(--radius-control); background: var(--surface);
      color: var(--ink); border: 1px solid var(--line-strong); border-top: 3px solid var(--tone);
      box-shadow: 0 12px 32px rgb(0 0 0 / 0.28), 0 2px 6px rgb(0 0 0 / 0.18);
      animation: in 160ms ease-out; overflow: hidden; }
    .toast.success { --tone: var(--success); }
    .toast.warning { --tone: var(--warning); }
    .toast.error { --tone: var(--danger); }
    .head { display: grid; grid-template-columns: auto 1fr auto; align-items: center; gap: 0.6rem; padding: 0.65rem 0.5rem 0.65rem 0.8rem; }
    .icon { display: grid; place-items: center; width: 1.5rem; height: 1.5rem; border-radius: 50%; color: #fff; background: var(--tone); }
    .icon svg { width: 0.9rem; height: 0.9rem; fill: none; stroke: currentColor; stroke-width: 2.4; stroke-linecap: round; stroke-linejoin: round; }
    .title { font-size: var(--step-0); font-weight: 650; line-height: 1.3; }
    .close { border: 0; background: none; color: var(--muted); font-size: 1.3rem; line-height: 1; padding: 0.1rem 0.35rem; cursor: pointer; border-radius: 6px; }
    .close:hover { color: var(--ink); background: var(--surface-sunk); }
    .message { margin: 0; padding: 0.6rem 0.8rem 0.7rem; border-top: 1px solid var(--line); font-size: var(--step--1); line-height: 1.45; color: var(--ink-soft); }
    @keyframes in { from { opacity: 0; transform: translateY(-0.5rem); } }
    @media (prefers-reduced-motion: reduce) { .toast { animation: none; } }
    /* a phone: at the very top across the width, the text a little larger */
    @media (max-width: 760px) {
      .stack { top: 0.5rem; left: 0.5rem; right: 0.5rem; width: auto; }
      .title { font-size: 1rem; }
      .message { font-size: 0.9rem; }
    }
  `,
})
export class Toaster {
  protected readonly toasts = inject(ToastService);
}
