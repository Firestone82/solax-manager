import { TestBed } from '@angular/core/testing';
import { InverterSnapshot } from '../../core/models';
import { EnergyFlow } from './energy-flow';

function snapshot(values: Partial<InverterSnapshot>): InverterSnapshot {
  return {
    ts: '2026-12-02T10:00:00Z', source: 'MODBUS', pvPower: 0, batteryPower: 0, batterySoc: 50,
    gridPower: 0, loadPower: 0, exportLimit: 3900, workMode: 'SELF_USE', remoteControl: false,
    batterySoh: null, batteryTemp: null, yieldToday: null, exportToday: null, importToday: null,
    ...values,
  } as InverterSnapshot;
}

describe('EnergyFlow', () => {
  it('animates only the lines power flows along, in the direction it flows', async () => {
    const fixture = TestBed.createComponent(EnergyFlow);
    fixture.componentRef.setInput('snapshot', snapshot({ pvPower: 5000, batteryPower: 1500, gridPower: -800, loadPower: 4300 }));
    await fixture.whenStable();

    const flows = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('path.flow')).map((p) => p.getAttribute('d'));
    expect(flows).toEqual(['M180 80 L180 121', 'M84 150 L151 150', 'M209 150 L276 150', 'M180 179 L180 220']);
    // straight lines only - no curves
    expect(flows.every((d) => !/[CQS]/.test(d!))).toBe(true);
  });

  it('keeps idle lines still and says so', async () => {
    const fixture = TestBed.createComponent(EnergyFlow);
    fixture.componentRef.setInput('snapshot', snapshot({ pvPower: 0, batteryPower: -20, gridPower: 10, loadPower: 300 }));
    await fixture.whenStable();

    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelectorAll('path.flow').length).toBe(1);
    expect(el.textContent).toContain('baterie v klidu');
  });
});
