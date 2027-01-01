import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import {
  Accepted,
  ActionEntry,
  AppConfig,
  ChargingPlan,
  ChargingState,
  ChargingSuggestion,
  ControlInfo,
  ModuleInfo,
  Operation,
  ReportDetail,
  ReportRecipient,
  ReportRun,
  Reports,
  Overview,
  Plan,
  Prices,
  Sample,
  SellingPlan,
  SellingState,
  StatsRange,
  Timeline,
  Weather,
  WorkMode,
} from './models';

@Injectable({ providedIn: 'root' })
export class ApiService {
  private readonly http = inject(HttpClient);

  config(): Promise<AppConfig> {
    return this.get('/api/config');
  }

  /** @param maxAge how old the inverter reading may be, seconds; the server's default otherwise */
  overview(maxAge?: number): Promise<Overview> {
    return this.get('/api/overview', maxAge ? { maxAge: String(maxAge) } : undefined);
  }

  prices(day: string): Promise<Prices> {
    return this.get('/api/prices', { day });
  }

  weather(day: string, days = 1): Promise<Weather> {
    return this.get('/api/weather', { day, days: String(days) });
  }

  timeline(day: string): Promise<Timeline> {
    return this.get('/api/timeline', { day });
  }

  plan(day: string): Promise<Plan> {
    return this.get('/api/plan', { day });
  }

  actions(day: string, onlyChanges: boolean, limit: number): Promise<ActionEntry[]> {
    return this.get('/api/actions', { day, onlyChanges: String(onlyChanges), limit: String(limit) });
  }

  selling(day?: string): Promise<SellingState> {
    return this.get('/api/selling', day ? { day } : undefined);
  }

  charging(day?: string): Promise<ChargingState> {
    return this.get('/api/charging', day ? { day } : undefined);
  }

  armCharging(body: {
    start?: string;
    end?: string;
    startNow?: boolean;
    durationMinutes?: number;
    power?: number;
    targetSoc?: number | null;
  }): Promise<ChargingPlan> {
    return this.post('/api/charging/arm', body);
  }

  cancelCharging(): Promise<Accepted> {
    return firstValueFrom(this.http.delete<Accepted>('/api/charging/arm')).catch(rethrow);
  }

  suggestCharging(targetSoc: number, power: number): Promise<ChargingSuggestion | null> {
    return this.get('/api/charging/suggest', { targetSoc: String(targetSoc), power: String(power) });
  }

  modules(): Promise<ModuleInfo[]> {
    return this.get('/api/modules');
  }

  controlInfo(): Promise<ControlInfo> {
    return this.get('/api/control/info');
  }

  modeWindow(mode: WorkMode, durationMinutes: number | null): Promise<Accepted> {
    return this.post('/api/control/mode-window', { mode, durationMinutes });
  }

  dailyStats(from: string, to: string): Promise<StatsRange> {
    return this.get('/api/stats/daily', { from, to });
  }

  samples(day: string): Promise<Sample[]> {
    return this.get('/api/stats/samples', { day });
  }

  setWorkMode(mode: WorkMode): Promise<Accepted> {
    return this.post('/api/control/work-mode', { mode });
  }

  charge(power: number, durationMinutes: number | null, targetSoc: number | null): Promise<Accepted> {
    return this.post('/api/control/charge', { power, durationMinutes, targetSoc });
  }

  exitRemoteControl(): Promise<Accepted> {
    return this.post('/api/control/remote-control/exit', {});
  }

  armSelling(body: {
    start?: string;
    end?: string;
    startNow?: boolean;
    durationMinutes?: number;
    power?: number;
    stopSoc?: number | null;
  }): Promise<SellingPlan> {
    return this.post('/api/selling/arm', body);
  }

  cancelSelling(): Promise<Accepted> {
    return firstValueFrom(this.http.delete<Accepted>('/api/selling/arm')).catch(rethrow);
  }

  operation(id: string): Promise<Operation> {
    return this.get(`/api/operations/${id}`);
  }

  replanSelling(): Promise<SellingPlan> {
    return this.post('/api/selling/replan', {});
  }

  reports(): Promise<Reports> {
    return this.get('/api/reports');
  }

  report(month: string): Promise<ReportDetail> {
    return this.get(`/api/reports/${month}`);
  }

  runReport(month: string, email: boolean): Promise<ReportRun> {
    return this.post(`/api/reports/${month}/run`, { email });
  }

  /** Mails a report made before; the template matters only for an address that is not configured. */
  sendReport(month: string, recipients: ReportRecipient[]): Promise<ReportRun> {
    return this.post(`/api/reports/${month}/send`, { recipients });
  }

  reportExcelUrl(month: string): string {
    return `/api/reports/${month}/excel`;
  }

  toggleModule(id: string, enabled: boolean): Promise<ModuleInfo> {
    return this.post(`/api/modules/${id}/enabled`, { enabled });
  }

  private get<T>(url: string, params?: Record<string, string>): Promise<T> {
    return firstValueFrom(this.http.get<T>(url, { params: new HttpParams({ fromObject: params ?? {} }) })).catch(rethrow);
  }

  private post<T>(url: string, body: unknown): Promise<T> {
    return firstValueFrom(this.http.post<T>(url, body)).catch(rethrow);
  }
}

/** Turns an HTTP failure into an Error carrying the server's own message. */
function rethrow(error: unknown): never {
  if (error instanceof HttpErrorResponse) {
    const serverMessage = typeof error.error === 'object' && error.error?.error;
    if (serverMessage) {
      throw new Error(serverMessage);
    }
    if (error.status === 0) {
      throw new Error('Aplikace na Raspberry Pi neodpovídá. Zkontroluj, že běží a že jsi ve stejné síti.');
    }
    throw new Error(`Server vrátil chybu ${error.status}.`);
  }
  throw error instanceof Error ? error : new Error(String(error));
}
