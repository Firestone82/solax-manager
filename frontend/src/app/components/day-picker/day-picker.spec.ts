import { TestBed } from '@angular/core/testing';
import { setZone } from '../../core/format';
import { DayPicker } from './day-picker';

function setup(day: string, allowTomorrow = true) {
  const fixture = TestBed.createComponent(DayPicker);
  fixture.componentRef.setInput('day', day);
  fixture.componentRef.setInput('today', '2026-12-04');
  fixture.componentRef.setInput('min', '2026-11-20');
  fixture.componentRef.setInput('allowTomorrow', allowTomorrow);
  const picked: string[] = [];
  fixture.componentInstance.dayChange.subscribe((d) => picked.push(d));
  return { fixture, picked };
}

describe('DayPicker', () => {
  beforeEach(() => setZone('Europe/Prague'));

  it('offers today, tomorrow, the arrows and a date', async () => {
    const { fixture, picked } = setup('2026-12-04');
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const button = (text: string) => Array.from(el.querySelectorAll('button')).find((b) => b.textContent === text)!;

    button('Zítra').click();
    el.querySelector<HTMLButtonElement>('[aria-label="Předchozí den"]')!.click();
    const input = el.querySelector<HTMLInputElement>('input[type=date]')!;
    input.value = '2026-11-28';
    input.dispatchEvent(new Event('change'));

    expect(picked).toEqual(['2026-12-05', '2026-12-03', '2026-11-28']);
    expect(input.max).toBe('2026-12-05');
    expect(input.min).toBe('2026-11-20');
    expect(button('Dnes').classList).toContain('on');
  });

  it('stops at the first recorded day and, without tomorrow, at today', async () => {
    const { fixture } = setup('2026-11-20', false);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector<HTMLButtonElement>('[aria-label="Předchozí den"]')!.disabled).toBe(true);
    expect(Array.from(el.querySelectorAll('button')).some((b) => b.textContent === 'Zítra')).toBe(false);
    expect(el.querySelector('.date')!.textContent).toContain('20. 11.');
  });
});
