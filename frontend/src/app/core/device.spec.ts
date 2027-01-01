import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { deviceInterceptor, DeviceService, MAX_DEVICE_NAME, suggestDeviceName } from './device';

describe('DeviceService', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([deviceInterceptor])), provideHttpClientTesting()],
    });
  });

  it('asks an unnamed browser once per visit', () => {
    const device = TestBed.inject(DeviceService);
    expect(device.shouldAsk()).toBe(true);
    device.skip();
    expect(device.shouldAsk()).toBe(false);
  });

  it('keeps a trimmed name and forgets an empty one', () => {
    const device = TestBed.inject(DeviceService);
    device.save('  Pavel   telefon ');
    expect(device.name()).toBe('Pavel telefon');
    expect(localStorage.getItem('solax.deviceName')).toBe('Pavel telefon');
    expect(device.shouldAsk()).toBe(false);

    device.save('x'.repeat(100));
    expect(device.name()!.length).toBe(MAX_DEVICE_NAME);

    device.save('   ');
    expect(device.name()).toBeNull();
    expect(localStorage.getItem('solax.deviceName')).toBeNull();
  });

  it('sends the name, encoded, with API requests only', () => {
    TestBed.inject(DeviceService).save('Pavlův telefon');
    const http = TestBed.inject(HttpClient);
    const backend = TestBed.inject(HttpTestingController);

    http.get('/api/config').subscribe();
    http.get('/icon.svg').subscribe();

    expect(backend.expectOne('/api/config').request.headers.get('X-Device-Name')).toBe(encodeURIComponent('Pavlův telefon'));
    expect(backend.expectOne('/icon.svg').request.headers.has('X-Device-Name')).toBe(false);
  });

  it('suggests a name after the system', () => {
    expect(suggestDeviceName('Mozilla/5.0 (Linux; Android 14; Pixel 8) Chrome/131.0 Mobile Safari/537.36')).toBe('Telefon (Android)');
    expect(suggestDeviceName('Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X)')).toBe('iPhone');
    expect(suggestDeviceName('Mozilla/5.0 (Windows NT 10.0; Win64; x64)')).toBe('PC (Windows)');
  });
});
