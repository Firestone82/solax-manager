import { Component, viewChild } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ChartFrame } from './chart-frame';

@Component({
  imports: [ChartFrame],
  template: `<section appChartFrame><button type="button">uvnitř</button></section><p>venku</p>`,
})
class Host {
  readonly frame = viewChild.required(ChartFrame);
}

describe('ChartFrame', () => {
  it('opens a panel over the page, makes its chart taller and closes on Escape or a click outside', async () => {
    const fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
    const frame = fixture.componentInstance.frame();
    const section = (fixture.nativeElement as HTMLElement).querySelector('section')!;

    expect(frame.height(240)).toBe(240);

    frame.show();
    await fixture.whenStable();
    expect(section.classList).toContain('chart-open');
    expect(document.body.classList).toContain('chart-frame-open');
    expect(frame.height(100)).toBeGreaterThan(100);

    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await fixture.whenStable();
    expect(section.classList).not.toContain('chart-open');
    expect(document.body.classList).not.toContain('chart-frame-open');

    frame.show();
    section.querySelector('button')!.dispatchEvent(new Event('pointerdown', { bubbles: true }));
    expect(frame.open()).toBe(true);
    (fixture.nativeElement as HTMLElement).querySelector('p')!.dispatchEvent(new Event('pointerdown', { bubbles: true }));
    expect(frame.open()).toBe(false);
  });
});
