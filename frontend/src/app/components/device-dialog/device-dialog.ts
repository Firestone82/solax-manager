import { Component, ElementRef, inject, signal, viewChild } from '@angular/core';
import { DeviceService, MAX_DEVICE_NAME, suggestDeviceName } from '../../core/device';
import { ToastService } from '../../core/toast';

/**
 * Names this browser, so the activity log says which device a change came from. Asked once
 * when the dashboard opens unnamed; opened again from the bar to rename it.
 */
@Component({
  selector: 'app-device-dialog',
  template: `
    <dialog #dialog (cancel)="onCancel()">
      <form method="dialog" (submit)="$event.preventDefault(); submit()">
        <header>
          <h2>{{ renaming() ? 'Přejmenovat zařízení' : 'Jak se jmenuje toto zařízení?' }}</h2>
          <button type="button" class="close" aria-label="Zavřít" (click)="dismiss()">×</button>
        </header>

        <p class="lead">
          Změny udělané odsud se v aktivitě zapíšou s tímto názvem, takže bude vidět, z jakého zařízení přišly.
          Název zůstává jen v tomto prohlížeči.
        </p>

        <div class="field">
          <label for="device-name">Název zařízení</label>
          <div class="input">
            <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="4" width="13" height="10" rx="1.5" /><path d="M7 18h5M9.5 14v4" /><rect x="17" y="9" width="5" height="11" rx="1.2" /></svg>
            <input #field id="device-name" type="text" [value]="value()" (input)="value.set($any($event.target).value)" name="deviceName" [attr.maxlength]="max"
                   autocomplete="off" autocapitalize="sentences" enterkeyhint="done" placeholder="např. Pavel – telefon"
                   aria-describedby="device-name-preview" required>
            <span class="count" [class.full]="value().length >= max" aria-hidden="true">{{ value().length }}/{{ max }}</span>
          </div>
          <p class="preview" id="device-name-preview">
            V aktivitě: <span class="chip"><b>Ručně</b> · {{ value().trim() || '…' }}</span>
          </p>
        </div>

        <p class="hint">Bez přihlášení – název říká, které zařízení to bylo, ne kdo u něj seděl.</p>

        <footer>
          @if (renaming()) {
            <button type="button" class="btn" (click)="dismiss()">Zrušit</button>
          } @else {
            <button type="button" class="btn" (click)="dismiss()">Teď ne</button>
          }
          <button type="submit" class="btn primary" [disabled]="!value().trim()">Uložit</button>
        </footer>
      </form>
    </dialog>
  `,
  styles: `
    dialog {
      width: min(28rem, calc(100vw - 2rem)); padding: 0; border: 1px solid var(--line);
      border-radius: var(--radius-panel); background: var(--surface); color: var(--ink); box-shadow: var(--shadow);
    }
    dialog::backdrop { background: rgba(15, 23, 42, 0.45); }
    form { display: grid; gap: 0.9rem; padding: 1.1rem 1.25rem; }
    header { display: flex; justify-content: space-between; align-items: center; gap: 1rem; }
    h2 { font-size: var(--step-1); }
    .close { border: 0; background: none; font-size: 1.5rem; cursor: pointer; color: var(--muted); }
    .lead { color: var(--ink-soft); font-size: var(--step--1); }
    .field { display: grid; gap: 0.45rem; }
    .field label { font-size: var(--step--1); font-weight: 650; color: var(--ink-soft); }
    .input { position: relative; display: flex; align-items: center; }
    .input svg {
      position: absolute; left: 0.75rem; width: 1.2rem; height: 1.2rem; pointer-events: none;
      fill: none; stroke: var(--muted); stroke-width: 1.8; stroke-linecap: round; stroke-linejoin: round;
      transition: stroke 120ms;
    }
    .input:focus-within svg { stroke: var(--accent); }
    .input input { min-height: 2.9rem; padding: 0.5rem 3.6rem 0.5rem 2.6rem; font-size: var(--step-0); font-weight: 600; }
    .count {
      position: absolute; right: 0.75rem; font-size: 0.75rem; color: var(--faint);
      font-variant-numeric: tabular-nums; pointer-events: none;
    }
    .count.full { color: var(--warning); }
    .preview { font-size: var(--step--1); color: var(--muted); }
    .chip {
      display: inline-block; max-width: 100%; padding: 0.1rem 0.5rem; border-radius: 999px; vertical-align: middle;
      background: var(--accent-soft); color: var(--accent); font-weight: 600;
      overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    }
    .chip b { font-weight: 750; }
    .hint { font-size: var(--step--1); color: var(--muted); }
    footer { display: flex; justify-content: flex-end; gap: 0.5rem; }
  `,
})
export class DeviceDialog {
  private readonly device = inject(DeviceService);
  private readonly toast = inject(ToastService);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');
  private readonly field = viewChild.required<ElementRef<HTMLInputElement>>('field');

  protected readonly max = MAX_DEVICE_NAME;
  protected readonly renaming = signal(false);
  protected readonly value = signal('');

  /** Asks for a name when this browser has none; once per visit. */
  askIfUnnamed(): void {
    if (this.device.shouldAsk()) this.open();
  }

  open(): void {
    const current = this.device.name();
    this.renaming.set(!!current);
    this.value.set(current ?? suggestDeviceName(navigator.userAgent));
    this.dialog().nativeElement.showModal();
    // after the suggestion is rendered into the field, so typing replaces it
    setTimeout(() => this.field().nativeElement.select());
  }

  protected submit(): void {
    if (!this.value().trim()) return;
    this.device.save(this.value());
    this.dialog().nativeElement.close();
    this.toast.success(`Zařízení se jmenuje „${this.device.name()}“`);
  }

  protected dismiss(): void {
    this.onCancel();
    this.dialog().nativeElement.close();
  }

  /** Closed without saving (also by Esc): not asked again until the next visit. */
  protected onCancel(): void {
    if (!this.renaming()) this.device.skip();
  }
}
