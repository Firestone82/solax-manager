import { TestBed } from '@angular/core/testing';
import { setZone } from '../../core/format';
import { Timeline } from '../../core/models';
import { ModeChart } from './mode-chart';

const timeline = {
  dayStart: '2026-12-01T23:00:00Z',
  dayEnd: '2026-12-02T23:00:00Z',
  now: '2026-12-02T15:00:00Z',
  modes: [
    { from: '2026-12-01T23:00:00Z', to: '2026-12-02T15:00:00Z', mode: 'SELF_USE', origin: 'system' },
  ],
  windows: [
    { from: '2026-12-02T09:00:00Z', to: '2026-12-02T13:00:00Z', mode: 'FEED_IN_PRIORITY', origin: 'battery' },
  ],
  sessions: [{
    id: 3, kind: 'DISCHARGE', transport: 'CLOUD', origin: 'selling', startedAt: '2026-12-02T14:00:00Z',
    endsAt: '2026-12-02T15:00:00Z', targetSoc: null, power: 4600, restoreMode: null, state: 'ACTIVE',
    endedAt: null, endReason: null, mode: null, managed: false,
  }],
  supply: [],
  supplySimulated: true,
  liveModeMismatch: false,
} as unknown as Timeline;

describe('ModeChart', () => {
  beforeEach(() => setZone('Europe/Prague'));

  it('draws the persistent mode, remote windows striped and selling on its own lane', async () => {
    const fixture = TestBed.createComponent(ModeChart);
    fixture.componentRef.setInput('timeline', timeline);
    await fixture.whenStable();

    const el = fixture.nativeElement as HTMLElement;
    const labels = Array.from(el.querySelectorAll('.lane-label')).map((t) => t.textContent);
    expect(labels).toEqual(['Trvalý režim', 'Dálkové řízení']);
    expect(el.querySelectorAll('rect[fill="url(#remote-stripes)"]').length).toBe(1);
    expect(el.querySelector('rect[fill="var(--sell)"]')).not.toBeNull();
    expect(el.querySelector('line.now')).not.toBeNull();
  });
});
