import { Component, inject } from '@angular/core';
import { OperationService } from '../../core/operations';

/** What an action started from the dashboard is doing right now, step by step. */
@Component({
  selector: 'app-progress-dialog',
  template: `
    @if (ops.current(); as op) {
      @if (!ops.hidden()) {
        <div class="backdrop" (click)="ops.close()"></div>
        <section class="dialog" role="dialog" aria-modal="true" aria-labelledby="progress-title" [class]="'dialog ' + op.state.toLowerCase()">
          <header>
            <h2 id="progress-title">{{ op.title }}</h2>
            <button type="button" class="close" (click)="ops.close()" [attr.aria-label]="op.state === 'RUNNING' ? 'Skrýt, poběží dál' : 'Zavřít'">×</button>
          </header>
          <ol class="steps" aria-live="polite">
            @for (s of op.steps; track $index) {
              <li [class]="s.state.toLowerCase()">
                <span class="icon" aria-hidden="true">
                  @switch (s.state) {
                    @case ('RUNNING') { <i class="spinner"></i> }
                    @case ('DONE') { <svg viewBox="0 0 16 16"><path d="M3 8.5l3.2 3L13 4.5" /></svg> }
                    @case ('FAILED') { <svg viewBox="0 0 16 16"><path d="M4 4l8 8M12 4l-8 8" /></svg> }
                  }
                </span>
                <span class="text">{{ s.text }}</span>
              </li>
            }
          </ol>
          @if (op.state !== 'RUNNING') {
            <p class="result" role="status">{{ op.state === 'DONE' ? 'Hotovo' : 'Nepodařilo se' }}@if (op.message) {: {{ op.message }}}</p>
            <div class="actions"><button type="button" class="btn" (click)="ops.close()">Zavřít</button></div>
          } @else {
            <p class="hint">Střídač odpovídá s prodlevou, ověření může trvat až minutu a půl. Okno jde zavřít, akce poběží dál.</p>
          }
        </section>
      } @else if (op.state === 'RUNNING') {
        <button type="button" class="chip" (click)="ops.hidden.set(false)"><i class="spinner"></i>{{ op.title }}…</button>
      }
    }
  `,
  styles: `
    .backdrop { position: fixed; inset: 0; z-index: 1100; background: rgb(15 23 42 / 0.5); }
    .dialog { position: fixed; z-index: 1101; left: 50%; top: 50%; transform: translate(-50%, -50%); width: min(30rem, calc(100vw - 2rem));
      max-height: calc(100vh - 2rem); overflow: auto; padding: 1.1rem 1.25rem; border-radius: var(--radius-panel);
      background: var(--surface); border: 1px solid var(--line); box-shadow: var(--shadow); display: grid; gap: 0.85rem; }
    header { display: flex; justify-content: space-between; align-items: center; gap: 1rem; }
    h2 { font-size: var(--step-1); }
    .close { border: 0; background: none; font-size: 1.5rem; line-height: 1; color: var(--muted); cursor: pointer; padding: 0 0.25rem; }
    .steps { list-style: none; margin: 0; padding: 0; display: grid; gap: 0.55rem; }
    .steps li { display: grid; grid-template-columns: 1.25rem 1fr; gap: 0.6rem; align-items: start; color: var(--ink); }
    .steps li.done { color: var(--ink-soft); }
    .steps li.failed { color: var(--danger); }
    .icon { display: grid; place-items: center; height: 1.4rem; }
    .icon svg { width: 1rem; height: 1rem; fill: none; stroke: currentColor; stroke-width: 2.2; stroke-linecap: round; stroke-linejoin: round; }
    .steps li.done .icon { color: var(--success); }
    .spinner { display: inline-block; width: 0.95rem; height: 0.95rem; border-radius: 50%; border: 2px solid var(--line-strong);
      border-top-color: var(--accent); animation: spin 0.8s linear infinite; }
    @keyframes spin { to { transform: rotate(360deg); } }
    @media (prefers-reduced-motion: reduce) { .spinner { animation-duration: 2.4s; } }
    .result { font-weight: 600; }
    .dialog.done .result { color: var(--success); }
    .dialog.failed .result { color: var(--danger); }
    .hint { font-size: var(--step--1); color: var(--muted); }
    .actions { display: flex; justify-content: flex-end; }
    .chip { position: fixed; z-index: 1100; right: 1rem; bottom: 1rem; display: inline-flex; align-items: center; gap: 0.5rem;
      padding: 0.5rem 0.85rem; border-radius: 999px; border: 1px solid var(--line); background: var(--surface); color: var(--ink);
      box-shadow: var(--shadow); cursor: pointer; font-size: var(--step--1); }
  `,
})
export class ProgressDialog {
  protected readonly ops = inject(OperationService);
}
