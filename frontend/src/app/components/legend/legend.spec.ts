import { TestBed } from '@angular/core/testing';
import { Legend } from './legend';

describe('Legend', () => {
  it('switches series off and on, and leaves fixed entries alone', async () => {
    const fixture = TestBed.createComponent(Legend);
    fixture.componentRef.setInput('items', [
      { key: 'a', label: 'A', color: 'red' },
      { key: 'b', label: 'B', color: 'blue' },
      { key: 'c', label: 'C', color: 'grey', fixed: true },
    ]);
    const changes: string[][] = [];
    fixture.componentInstance.hidden.subscribe((set) => changes.push([...set]));
    await fixture.whenStable();

    const el = fixture.nativeElement as HTMLElement;
    const buttons = el.querySelectorAll<HTMLButtonElement>('button.entry');
    expect(buttons.length).toBe(2);

    buttons[1].click();
    await fixture.whenStable();
    expect(changes.at(-1)).toEqual(['b']);
    expect(buttons[1].classList).toContain('off');
    expect(buttons[1].getAttribute('aria-pressed')).toBe('false');

    buttons[1].click();
    await fixture.whenStable();
    expect(changes.at(-1)).toEqual([]);
  });

  it('shows plain labels where the series cannot be switched off', async () => {
    const fixture = TestBed.createComponent(Legend);
    fixture.componentRef.setInput('items', [{ key: 'a', label: 'A', color: 'red' }]);
    fixture.componentRef.setInput('toggleable', false);
    await fixture.whenStable();

    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('button')).toBeNull();
    expect(el.querySelector('.entry')!.textContent).toContain('A');
  });
});
