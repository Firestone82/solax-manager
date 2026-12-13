import { Component, ElementRef, inject, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DeviceService, MAX_DEVICE_NAME, suggestDeviceName } from '../../core/device';
import { ToastService } from '../../core/toast';

/**
 * Names this browser, so the activity log says which device a change came from. Asked once
 * when the dashboard opens unnamed; opened again from the bar to rename it.
 */
@Component({
  selector: 'app-device-dialog',
  imports: [FormsModule],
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

        <label>Název zařízení
          <input #field type="text" [(ngModel)]="value" name="deviceName" [maxlength]="max" autocomplete="off"
                 placeholder="např. Pavel – telefon" required>
        </label>

        <p class="hint">Bez přihlášení – název říká, které zařízení to bylo, ne kdo u něj seděl.</p>

        <footer>
          @if (renaming()) {
            <button type="button" class="btn" (click)="dismiss()">Zrušit</button>
          } @else {
            <button type="button" class="btn" (click)="dismiss()">Teď ne</button>
          }
          <button type="submit" class="btn primary" [disabled]="!value.trim()">Uložit</button>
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
    label { display: grid; gap: 0.35rem; font-weight: 600; }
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
  protected value = '';

  /** Asks for a name when this browser has none; once per visit. */
  askIfUnnamed(): void {
    if (this.device.shouldAsk()) this.open();
  }

  open(): void {
    const current = this.device.name();
    this.renaming.set(!!current);
    this.value = current ?? suggestDeviceName(navigator.userAgent);
    this.dialog().nativeElement.showModal();
    queueMicrotask(() => this.field().nativeElement.select());
  }

  protected submit(): void {
    if (!this.value.trim()) return;
    this.device.save(this.value);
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
