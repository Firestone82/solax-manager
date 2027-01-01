/** Mirrors of the backend DTOs (me.firestone82.solaxmanager.api). Times are ISO instants. */

export type WorkMode = 'SELF_USE' | 'FEED_IN_PRIORITY' | 'BACKUP' | 'MANUAL';
export type SupplyState = 'HIGH' | 'LOW';
export type Transport = 'CLOUD' | 'MODBUS';

export interface AppConfig {
  allowControl: boolean;
  currency: string;
  pvPeak: number;
  refreshSeconds: number;
  zone: string;
  /** No GPIO input (not a Raspberry Pi) - the supply is always the default. */
  supplyFixed: boolean;
  reserveSoc: number;
  maxExport: number;
  defaultChargePower: number;
  /** First day anything was recorded - how far back the dashboard can go. */
  historyFrom: string;
}

export interface InverterSnapshot {
  readAt: string;
  modbus: boolean;
  cloud: boolean;
  batterySoc: number | null;
  batterySoh: number | null;
  batteryPower: number | null;
  batteryTemperature: number | null;
  pvPower: number | null;
  gridPower: number | null;
  loadPower: number | null;
  inverterPower: number | null;
  inverterTemperature: number | null;
  workMode: WorkMode | null;
  exportLimit: number | null;
  remoteControl: boolean | null;
  deviceStatus: number | null;
  dailyYield: number | null;
  dailyExport: number | null;
  dailyImport: number | null;
  dailyCharged: number | null;
  dailyDischarged: number | null;
  inverterSn: string | null;
}

export interface RemoteSession {
  id: number;
  kind: 'DISCHARGE' | 'CHARGE' | 'CHARGE_TO_SOC' | 'MODE_WINDOW';
  transport: Transport;
  origin: string;
  startedAt: string;
  endsAt: string | null;
  targetSoc: number | null;
  power: number;
  restoreMode: WorkMode | null;
  state: 'ACTIVE' | 'ENDED';
  endedAt: string | null;
  endReason: string | null;
  mode: WorkMode | null;
  managed: boolean;
}

export type PlanState = 'ARMED' | 'RUNNING' | 'DONE' | 'CANCELLED' | 'SKIPPED' | 'FAILED' | 'REJECTED';

export interface SellingPlan {
  id: number;
  day: string;
  start: string;
  end: string;
  peakAt: string | null;
  peakPrice: number | null;
  averagePrice: number | null;
  dischargePower: number;
  /** Selling stops at this charge; null = at the reserve. */
  stopSoc: number | null;
  expectedKwh: number | null;
  expectedRevenue: number | null;
  manual: boolean;
  state: PlanState;
  reason: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface DailyStats {
  day: string;
  yieldKwh: number;
  exportKwh: number;
  importKwh: number;
  chargedKwh: number;
  dischargedKwh: number;
  exportMeteredKwh: number;
  exportSecondKwh: number;
  exportRevenue: number;
  importCost: number;
  soldKwh: number;
  soldRevenue: number;
  minSoc: number | null;
  maxSoc: number | null;
}

export interface ModeChange {
  id: number;
  ts: string;
  from: WorkMode | null;
  to: WorkMode;
  origin: string;
  transport: Transport | null;
}

export interface ModeInfo {
  effective: WorkMode | null;
  effectiveLabel: string;
  persistent: WorkMode | null;
  persistentLabel: string;
  window: RemoteSession | null;
}

export interface Overview {
  time: string;
  inverter: { snapshot: InverterSnapshot; workModeLabel: string; deviceStatusLabel: string | null };
  mode: ModeInfo;
  supply: SupplyState;
  supplyLabel: string;
  supplyFixed: boolean;
  price: {
    current: number | null;
    next: number | null;
    currentFrom: string | null;
    currentTo: string | null;
    secondSupplyPrice: number;
    exportPaysSpot: boolean;
    level: string | null;
    /** The day's cheapest and dearest interval. */
    dayMin: PriceSlot | null;
    dayMax: PriceSlot | null;
  };
  weather: { currentQuality: number | null; currentLabel: string | null; nextThreeHours: number | null; temperature: number | null };
  session: RemoteSession | null;
  selling: SellingPlan | null;
  modbusBudget: { used: number; limit: number; nextFreeAt: string | null; consecutiveFailures: number };
  connectivity: { modbusEnabled: boolean; modbusAvailable: boolean; cloudEnabled: boolean; weatherConfigured: boolean };
  calendar: { season: 'SUMMER' | 'WINTER'; dayOff: boolean; holiday: string | null };
  today: DailyStats;
  lastModeChange: ModeChange | null;
  /** Rebuilt from the records of a past moment rather than read now. */
  history: boolean;
  /** Odd behaviour of the battery in the last 7 days (whatever moment is shown) - what the statistics tab counts. */
  anomalies: Anomaly[];
}

export interface PriceSlot {
  start: string;
  end: string;
  price: number;
  level: string | null;
}

export interface Prices {
  day: string;
  slots: PriceSlot[];
  plans: SellingPlan[];
  charges: ChargingPlan[];
  /** Selling and charging remote control sessions of the day. */
  sessions: RemoteSession[];
  sellFrom: string;
  sellTo: string;
  sellMinPrice: number;
  /** The morning sale (after a night charge from the grid); null when it is off. */
  morningSellFrom: string | null;
  morningSellTo: string | null;
  morningSellMinPrice: number | null;
  exportCloseBelow: number;
  exportOpenAt: number;
  exportFrom: string;
  exportTo: string;
  secondSupplyPrice: number;
}

export interface WeatherHour {
  hour: string;
  quality: number;
  weather: string;
  label: string;
  cloudCover: number | null;
  temperature: number | null;
  past: boolean;
}

export interface Weather {
  day: string;
  hours: WeatherHour[];
  sunnyThreshold: number;
  stormThreshold: number;
  stormClearThreshold: number;
  configured: boolean;
}

export interface ModeSegment {
  from: string;
  to: string;
  mode: WorkMode;
  label: string;
  origin: string | null;
}

export interface SupplySegment {
  from: string;
  to: string;
  state: SupplyState;
}

export interface Timeline {
  day: string;
  dayStart: string;
  dayEnd: string;
  now: string;
  modes: ModeSegment[];
  windows: ModeSegment[];
  supply: SupplySegment[];
  supplyFixed: boolean;
  sessions: RemoteSession[];
  liveMode: WorkMode | null;
  liveModeMismatch: boolean;
}

export interface ActionEntry {
  id: number;
  ts: string;
  module: string;
  type: string;
  title: string;
  detail: string | null;
  success: boolean;
  changed: boolean;
  /** The device a dashboard action came from; null for what the automation did by itself. */
  source: ActionSource | null;
}

export interface ActionSource {
  /** What the device is called in the dashboard. */
  name: string | null;
  /** System and browser, e.g. "Android · Chrome". */
  device: string | null;
  address: string | null;
}

export interface PlannedAction {
  module: string;
  at: string;
  until: string | null;
  title: string;
  detail: string | null;
}

export interface Plan {
  day: string;
  now: string;
  planned: PlannedAction[];
  executed: ActionEntry[];
}

export interface Fact {
  label: string;
  value: string;
}

export interface InfoTable {
  title: string;
  columns: string[];
  rows: string[][];
  note: string | null;
}

export interface PlannedItem {
  at: string;
  until: string | null;
  title: string;
  detail: string | null;
}

export interface ModuleInfo {
  id: string;
  name: string;
  description: string;
  enabled: boolean;
  facts: Fact[];
  tables: InfoTable[];
  today: PlannedItem[];
}

export interface ControlInfo {
  facts: Fact[];
  tables: InfoTable[];
}

export interface StatsRange {
  from: string;
  to: string;
  days: DailyStats[];
  currency: string;
  /** Odd behaviour of the battery, oldest first. */
  anomalies: Anomaly[];
  /** The capacity each checked day's charging and discharging implied. */
  battery: BatteryDay[];
  /** Nominal battery capacity, kWh. */
  batteryCapacity: number;
  checksEnabled: boolean;
  failures: ActionFailure[];
}

/** Repeated failures of the same action on one day, with the most recent details. */
export interface ActionFailure {
  id: number;
  latest: string;
  module: string;
  title: string;
  detail: string | null;
  count: number;
}

export interface StatsDay {
  samples: Sample[];
  anomalies: Anomaly[];
}

export type AnomalyKind = 'SOC_JUMP' | 'CAPACITY' | 'CHARGE_IDLE' | 'DISCHARGE_IDLE' | 'TEMPERATURE';

/** Something odd the statistics found in a day's samples. */
export interface Anomaly {
  day: string;
  kind: AnomalyKind;
  severity: 'INFO' | 'WARNING';
  start: string;
  end: string;
  title: string;
  detail: string;
}

/** kWh per 100 % of charge a day's charging and discharging implied; null when the battery moved too little. */
export interface BatteryDay {
  day: string;
  chargeCapacity: number | null;
  dischargeCapacity: number | null;
}

export interface Sample {
  ts: string;
  soc: number | null;
  pv: number | null;
  grid: number | null;
  load: number | null;
  battery: number | null;
}

export interface Accepted {
  accepted: boolean;
  message: string;
  /** Follow it at /api/operations/{id} while it runs. */
  operationId?: string | null;
}

export type OperationState = 'RUNNING' | 'DONE' | 'FAILED';

export interface OperationStep {
  text: string;
  state: OperationState;
  at: string;
}

/** An action started from the dashboard, step by step. */
export interface Operation {
  id: string;
  title: string;
  startedAt: string;
  finishedAt: string | null;
  state: OperationState;
  message: string | null;
  steps: OperationStep[];
}

export interface SellingState {
  current: SellingPlan | null;
  today: SellingPlan[];
  enabled: boolean;
  nextPlanning: string | null;
  cloudAvailable: boolean;
  dischargePower: number;
  /** Every sale stops here at the latest, %. */
  reserve: number;
}

export type ChargingPlanState = 'ARMED' | 'RUNNING' | 'DONE' | 'CANCELLED' | 'SKIPPED' | 'FAILED';

export interface ChargingPlan {
  id: number;
  day: string;
  start: string;
  end: string;
  power: number;
  targetSoc: number | null;
  averagePrice: number | null;
  expectedKwh: number | null;
  expectedCost: number | null;
  state: ChargingPlanState;
  reason: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface ChargingState {
  day: string;
  current: ChargingPlan | null;
  plans: ChargingPlan[];
  cloudAvailable: boolean;
  defaultPower: number;
  maxPower: number;
}

export interface ChargingSuggestion {
  start: string;
  end: string;
  averagePrice: number;
  kwh: number;
  cost: number;
  reason: string;
}

/** A period of the monthly report; "grid" is the metered connection, "self" the second supply. kWh and CZK. */
export interface SummaryRow {
  date: string;
  yield: number;
  consumption: number;
  exportPriceGrid: number;
  importGrid: number;
  importSelf: number;
  importCostGrid: number;
  importCostSelf: number;
  exportGrid: number;
  exportSelf: number;
  exportRevenueGrid: number;
  exportRevenueSelf: number;
  selfConsummated: number;
  savings: number;
  selfUsePercentage: number;
}

export type ReportStep = 'METER' | 'INVERTER' | 'PRICES' | 'CALCULATION' | 'EXPORT' | 'MAIL';

/** An address the report goes to, in the template of its language. */
export interface ReportRecipient {
  address: string;
  template: string | null;
}

export interface ReportRun {
  id: number;
  month: string;
  /** SEND only mails a report made before. */
  trigger: 'SCHEDULE' | 'CATCH_UP' | 'MANUAL' | 'SEND';
  email: boolean;
  startedAt: string;
  finishedAt: string | null;
  status: 'RUNNING' | 'OK' | 'FAILED';
  step: ReportStep | null;
  message: string | null;
  emailsSent: number;
  /** Who got the report and who did not; empty in runs made before this was kept. */
  delivered: ReportRecipient[];
  undelivered: ReportRecipient[];
}

export interface ReportMonth {
  month: string;
  total: SummaryRow;
  /** The part of the second supply's cost charged for taking more than was sent. */
  surcharge: number;
  excel: boolean;
}

export interface Reports {
  scheduled: boolean;
  nextRun: string | null;
  mail: boolean;
  /** Who is set to get the report; empty when the dashboard may not control anything. */
  recipients: ReportRecipient[];
  directory: string;
  running: ReportRun | null;
  months: ReportMonth[];
  runs: ReportRun[];
}

export interface BestExportDay {
  rank: number;
  day: string;
  export: number;
  revenue: number;
  price: number;
}

export interface ReportDetail {
  month: string;
  total: SummaryRow;
  surcharge: number;
  daily: SummaryRow[];
  bestExportDays: BestExportDay[];
}
