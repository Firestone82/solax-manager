package me.firestone82.solaxmanager.api;

import me.firestone82.solaxmanager.activity.ActionEntry;
import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.automation.charging.ChargingPlan;
import me.firestone82.solaxmanager.automation.charging.ChargingService;
import me.firestone82.solaxmanager.automation.core.AutomationModule;
import me.firestone82.solaxmanager.automation.core.PlannedAction;
import me.firestone82.solaxmanager.automation.export.ExportProperties;
import me.firestone82.solaxmanager.automation.selling.SellingModule;
import me.firestone82.solaxmanager.automation.selling.SellingPlan;
import me.firestone82.solaxmanager.automation.selling.SellingProperties;
import me.firestone82.solaxmanager.automation.weather.WeatherModeProperties;
import me.firestone82.solaxmanager.common.IntegrationMode;
import me.firestone82.solaxmanager.config.AppProperties;
import me.firestone82.solaxmanager.config.DashboardProperties;
import me.firestone82.solaxmanager.gpio.SupplyService;
import me.firestone82.solaxmanager.gpio.SupplyState;
import me.firestone82.solaxmanager.inverter.cloud.DeviceStatus;
import me.firestone82.solaxmanager.inverter.cloud.SolaxCloudProperties;
import me.firestone82.solaxmanager.inverter.control.InverterService;
import me.firestone82.solaxmanager.inverter.control.ModeChange;
import me.firestone82.solaxmanager.inverter.control.ModeChangeRepository;
import me.firestone82.solaxmanager.inverter.control.ModeService;
import me.firestone82.solaxmanager.inverter.control.RemoteControlService;
import me.firestone82.solaxmanager.inverter.control.RemoteSession;
import me.firestone82.solaxmanager.inverter.control.RemoteSessionRepository;
import me.firestone82.solaxmanager.inverter.modbus.ModbusGateway;
import me.firestone82.solaxmanager.inverter.modbus.ModbusProperties;
import me.firestone82.solaxmanager.inverter.modbus.WriteBudget;
import me.firestone82.solaxmanager.inverter.model.InverterSnapshot;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import me.firestone82.solaxmanager.prices.PriceProperties;
import me.firestone82.solaxmanager.prices.PriceService;
import me.firestone82.solaxmanager.prices.PriceSlot;
import me.firestone82.solaxmanager.season.CzechHolidays;
import me.firestone82.solaxmanager.season.Season;
import me.firestone82.solaxmanager.season.SeasonService;
import me.firestone82.solaxmanager.stats.Anomaly;
import me.firestone82.solaxmanager.stats.AnomalyService;
import me.firestone82.solaxmanager.stats.DailyStats;
import me.firestone82.solaxmanager.stats.StatsService;
import me.firestone82.solaxmanager.weather.WeatherHour;
import me.firestone82.solaxmanager.weather.WeatherProperties;
import me.firestone82.solaxmanager.weather.WeatherService;
import me.firestone82.solaxmanager.weather.WeatherType;
import me.firestone82.solaxmanager.gpio.GpioProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Read-only endpoints the dashboard is drawn from.
 */
@RestController
@RequestMapping("/api")
public class DashboardController {

    private final Clock clock;
    private final AppProperties app;
    private final DashboardProperties dashboard;
    private final InverterService inverter;
    private final RemoteControlService remote;
    private final RemoteSessionRepository sessions;
    private final ModeChangeRepository modeChanges;
    private final SupplyService supply;
    private final PriceService prices;
    private final WeatherService weather;
    private final SeasonService seasons;
    private final ActionLog actions;
    private final StatsService stats;
    private final SellingModule selling;
    private final SellingProperties sellingProperties;
    private final ExportProperties exportProperties;
    private final WeatherModeProperties weatherModeProperties;
    private final WriteBudget budget;
    private final ModbusGateway modbusGateway;
    private final List<AutomationModule> modules;
    private final ModbusProperties modbusProperties;
    private final SolaxCloudProperties cloudProperties;
    private final GpioProperties gpioProperties;
    private final PriceProperties priceProperties;
    private final WeatherProperties weatherProperties;
    private final ModeService modes;
    private final ChargingService charging;
    private final AnomalyService anomalies;

    public DashboardController(Clock clock, AppProperties app, DashboardProperties dashboard, InverterService inverter,
                               RemoteControlService remote, RemoteSessionRepository sessions,
                               ModeChangeRepository modeChanges, SupplyService supply, PriceService prices,
                               WeatherService weather, SeasonService seasons, ActionLog actions, StatsService stats,
                               SellingModule selling, SellingProperties sellingProperties,
                               ExportProperties exportProperties, WeatherModeProperties weatherModeProperties,
                               WriteBudget budget, ModbusGateway modbusGateway, List<AutomationModule> modules,
                               ModbusProperties modbusProperties, SolaxCloudProperties cloudProperties,
                               GpioProperties gpioProperties, PriceProperties priceProperties,
                               WeatherProperties weatherProperties, ModeService modes, ChargingService charging,
                               AnomalyService anomalies) {
        this.clock = clock;
        this.app = app;
        this.dashboard = dashboard;
        this.inverter = inverter;
        this.remote = remote;
        this.sessions = sessions;
        this.modeChanges = modeChanges;
        this.supply = supply;
        this.prices = prices;
        this.weather = weather;
        this.seasons = seasons;
        this.actions = actions;
        this.stats = stats;
        this.selling = selling;
        this.sellingProperties = sellingProperties;
        this.exportProperties = exportProperties;
        this.weatherModeProperties = weatherModeProperties;
        this.budget = budget;
        this.modbusGateway = modbusGateway;
        this.modules = modules;
        this.modbusProperties = modbusProperties;
        this.cloudProperties = cloudProperties;
        this.gpioProperties = gpioProperties;
        this.priceProperties = priceProperties;
        this.weatherProperties = weatherProperties;
        this.modes = modes;
        this.charging = charging;
        this.anomalies = anomalies;
    }

    // ------------------------------------------------------------------ config

    /** @param historyFrom the first day anything was recorded - how far back the dashboard can go */
    /**
     * @param supplyFixed no GPIO input (not a Raspberry Pi) - the supply is always the default
     * @param historyFrom the first day anything was recorded - how far back the dashboard can go
     */
    public record ConfigDto(boolean allowControl, String currency, int pvPeak, int refreshSeconds, String zone,
                            boolean supplyFixed, int reserveSoc, int maxExport, int defaultChargePower,
                            LocalDate historyFrom) {
    }

    @GetMapping("/config")
    public ConfigDto config(@org.springframework.beans.factory.annotation.Value("${automation.charging.default-power}") int chargePower) {
        return new ConfigDto(dashboard.allowControl(), dashboard.currency(), dashboard.pvPeak(), dashboard.refreshSeconds(),
                app.zone().getId(), supply.isFixed(), remote.reserveSoc(), exportProperties.power().maximum(), chargePower,
                stats.firstSampleDay().orElse(LocalDate.now(clock)));
    }

    // ------------------------------------------------------------------ overview

    public record InverterDto(InverterSnapshot snapshot, String workModeLabel, String deviceStatusLabel) {
    }

    /**
     * @param level   price level of the running interval: low, medium or high
     * @param dayMin  the day's lowest interval
     * @param dayMax  the day's highest interval
     */
    public record PriceDto(Double current, Double next, Instant currentFrom, Instant currentTo, double secondSupplyPrice,
                           boolean exportPaysSpot, String level, PriceSlotDto dayMin, PriceSlotDto dayMax) {
    }

    private PriceSlotDto extreme(LocalDate day, boolean highest) {
        return prices.forDay(day).stream()
                .reduce((a, b) -> highest ? (b.price() > a.price() ? b : a) : (b.price() < a.price() ? b : a))
                .map(s -> new PriceSlotDto(s.start(), s.end(), s.price(), s.level()))
                .orElse(null);
    }

    public record WeatherNowDto(Double currentQuality, String currentLabel, Double nextThreeHours, Double temperature) {
    }

    public record BudgetDto(int used, int limit, Instant nextFreeAt, int consecutiveFailures) {
    }

    public record ConnectivityDto(boolean modbusEnabled, boolean modbusAvailable, boolean cloudEnabled, boolean weatherConfigured) {
    }

    public record CalendarDto(Season season, boolean dayOff, String holiday) {
    }

    /**
     * @param effective  the mode the inverter behaves like now
     * @param persistent its persistent work mode
     * @param window     the running mode window, if any
     */
    public record ModeDto(WorkMode effective, String effectiveLabel, WorkMode persistent, String persistentLabel,
                          RemoteSession window) {
    }

    /** @param anomalies odd behaviour of the battery in the last {@link #RECENT_ANOMALY_DAYS} days, whatever moment is shown */
    public record OverviewDto(Instant time, InverterDto inverter, ModeDto mode, SupplyState supply, String supplyLabel,
                              boolean supplyFixed, PriceDto price, WeatherNowDto weather, RemoteSession session,
                              SellingPlan selling, BudgetDto modbusBudget, ConnectivityDto connectivity,
                              CalendarDto calendar, DailyStats today, ModeChange lastModeChange, boolean history,
                              List<Anomaly> anomalies) {
    }

    /** How far back the overview reports odd behaviour - what the statistics tab counts as new. */
    static final int RECENT_ANOMALY_DAYS = 7;

    private List<Anomaly> recentAnomalies() {
        LocalDate today = LocalDate.now(clock);
        return anomalies.between(today.minusDays(RECENT_ANOMALY_DAYS - 1), today);
    }

    /**
     * @param day a past day to show the dashboard as that day ended; empty or today = now
     * @param at  a past moment to show the dashboard as it was then
     */
    @GetMapping("/overview")
    /** @param maxAge how old the inverter reading may be, seconds (at least 5); the configured cache otherwise */
    public OverviewDto overview(@RequestParam(required = false) LocalDate day, @RequestParam(required = false) Instant at,
                                @RequestParam(required = false) Integer maxAge) {
        Instant now = clock.instant();
        if (day != null && day.isBefore(LocalDate.now(clock))) {
            Instant start = day.atStartOfDay(clock.getZone()).toInstant();
            Instant end = day.plusDays(1).atStartOfDay(clock.getZone()).toInstant().minusMillis(1);
            return historical(end, stats.lastSampleBetween(start, end));
        }
        if (at != null && at.isBefore(now.minus(Duration.ofMinutes(2)))) {
            return historical(at, stats.sampleAt(at, Duration.ofMinutes(10)));
        }
        LocalDate today = LocalDate.now(clock);

        // the last reading at once - a fresh one takes seconds and is read in the background
        InverterSnapshot snapshot = maxAge == null ? inverter.latest() : inverter.latest(Duration.ofSeconds(Math.max(5, maxAge)));
        Optional<PriceSlot> current = prices.at(now);
        Optional<PriceSlot> next = current.flatMap(slot -> prices.at(slot.end()));

        Instant hour = now.truncatedTo(ChronoUnit.HOURS);
        Optional<WeatherHour> nowHour = weather.at(hour);

        ModeService.Effective effective = modes.effectiveCached();

        return new OverviewDto(
                now,
                new InverterDto(snapshot, Labels.mode(snapshot.workMode()),
                        snapshot.deviceStatus() == null ? null : DeviceStatus.describe(snapshot.deviceStatus())),
                new ModeDto(effective.mode(), Labels.mode(effective.mode()), effective.persistent(),
                        Labels.mode(effective.persistent()), effective.window()),
                supply.current(),
                supply.current().label(),
                supply.isFixed(),
                new PriceDto(current.map(PriceSlot::price).orElse(null), next.map(PriceSlot::price).orElse(null),
                        current.map(PriceSlot::start).orElse(null), current.map(PriceSlot::end).orElse(null),
                        prices.secondSupplyPrice(), supply.isMetered(), current.map(PriceSlot::level).orElse(null),
                        extreme(today, false), extreme(today, true)),
                new WeatherNowDto(nowHour.map(WeatherHour::quality).orElse(null),
                        nowHour.map(h -> WeatherType.parse(h.weather()).label()).orElse(null),
                        weather.averageQuality(hour, hour.plus(Duration.ofHours(3))).orElse(null),
                        nowHour.map(WeatherHour::temperature).orElse(null)),
                remote.active().orElse(null),
                selling.current().orElse(null),
                new BudgetDto(budget.used(), budget.limit(), budget.nextFreeAt().orElse(null), modbusGateway.consecutiveFailures()),
                new ConnectivityDto(modbusProperties.mode() != IntegrationMode.DISABLED, inverter.isModbusAvailable(),
                        inverter.isCloudEnabled(), weather.isConfigured()),
                new CalendarDto(seasons.seasonOf(today), seasons.isDayOff(today), CzechHolidays.name(today).orElse(null)),
                stats.forDay(today).orElse(DailyStats.empty(today)),
                modeChanges.last().orElse(null),
                false,
                recentAnomalies());
    }

    /**
     * The overview rebuilt from what was recorded: the inverter reading nearest the moment, the
     * persistent mode and the remote control running then, the supply, price and weather of that
     * time, and the day's plans and totals.
     */
    private OverviewDto historical(Instant at, Optional<StatsService.StoredSample> stored) {
        LocalDate day = at.atZone(clock.getZone()).toLocalDate();
        InverterSnapshot snapshot = stored.map(StatsService.StoredSample::snapshot)
                .orElseGet(() -> InverterSnapshot.builder(at).build());

        Optional<ModeChange> lastChange = modeChanges.lastBefore(at.plusMillis(1));
        WorkMode persistent = lastChange.map(ModeChange::to).orElse(snapshot.workMode());
        List<RemoteSession> around = sessions.overlapping(at, at.plusMillis(1));
        RemoteSession window = around.stream().filter(RemoteSession::isModeWindow).filter(s -> runningAt(s, at))
                .reduce((a, b) -> b).orElse(null);
        RemoteSession session = around.stream().filter(s -> s.kind().isEnergy()).filter(s -> runningAt(s, at))
                .reduce((a, b) -> b).orElse(null);
        WorkMode effective = window != null ? window.mode() : persistent;

        SupplyState supplyState = supply.lastBefore(at.plusMillis(1)).map(SupplyService.SupplyChange::state)
                .or(() -> stored.map(StatsService.StoredSample::metered).map(m -> m ? SupplyState.HIGH : SupplyState.LOW))
                .orElse(supply.current());

        Optional<PriceSlot> current = prices.at(at);
        Optional<PriceSlot> next = current.flatMap(slot -> prices.at(slot.end()));
        Instant hour = at.truncatedTo(ChronoUnit.HOURS);
        Optional<WeatherHour> atHour = weather.at(hour);

        List<SellingPlan> dayPlans = selling.forDay(day);
        SellingPlan sale = dayPlans.stream().filter(p -> !p.start().isAfter(at) && p.end().isAfter(at)).reduce((a, b) -> b)
                .or(() -> dayPlans.stream().reduce((a, b) -> b)).orElse(null);

        return new OverviewDto(
                at,
                new InverterDto(snapshot, Labels.mode(snapshot.workMode()),
                        snapshot.deviceStatus() == null ? null : DeviceStatus.describe(snapshot.deviceStatus())),
                new ModeDto(effective, Labels.mode(effective), persistent, Labels.mode(persistent), window),
                supplyState,
                supplyState.label(),
                supply.isFixed(),
                new PriceDto(current.map(PriceSlot::price).orElse(null), next.map(PriceSlot::price).orElse(null),
                        current.map(PriceSlot::start).orElse(null), current.map(PriceSlot::end).orElse(null),
                        prices.secondSupplyPrice(), supplyState.isMetered(), current.map(PriceSlot::level).orElse(null),
                        extreme(day, false), extreme(day, true)),
                new WeatherNowDto(atHour.map(WeatherHour::quality).orElse(null),
                        atHour.map(h -> WeatherType.parse(h.weather()).label()).orElse(null),
                        weather.averageQuality(hour, hour.plus(Duration.ofHours(3))).orElse(null),
                        atHour.map(WeatherHour::temperature).orElse(null)),
                session,
                sale,
                new BudgetDto(budget.used(), budget.limit(), budget.nextFreeAt().orElse(null), modbusGateway.consecutiveFailures()),
                new ConnectivityDto(modbusProperties.mode() != IntegrationMode.DISABLED, stored.isPresent(),
                        inverter.isCloudEnabled(), weather.isConfigured()),
                new CalendarDto(seasons.seasonOf(day), seasons.isDayOff(day), CzechHolidays.name(day).orElse(null)),
                stats.forDay(day).orElse(DailyStats.empty(day)),
                lastChange.orElse(null),
                true,
                recentAnomalies());
    }

    private static boolean runningAt(RemoteSession session, Instant at) {
        Instant end = session.endedAt() != null ? session.endedAt() : session.endsAt();
        return !session.startedAt().isAfter(at) && (end == null || end.isAfter(at));
    }

    // ------------------------------------------------------------------ prices

    public record PriceSlotDto(Instant start, Instant end, double price, String level) {
    }

    /**
     * @param plans    selling windows of the day
     * @param charges  charging (buying) windows of the day
     * @param sessions selling and charging remote control sessions of the day
     */
    public record PricesDto(LocalDate day, List<PriceSlotDto> slots, List<SellingPlan> plans, List<ChargingPlan> charges,
                            List<RemoteSession> sessions,
                            String sellFrom, String sellTo, double sellMinPrice,
                            String morningSellFrom, String morningSellTo, Double morningSellMinPrice,
                            double exportCloseBelow, double exportOpenAt, String exportFrom, String exportTo,
                            double secondSupplyPrice) {
    }

    @GetMapping("/prices")
    public PricesDto prices(@RequestParam(required = false) LocalDate day) {
        LocalDate d = day == null ? LocalDate.now(clock) : day;
        List<PriceSlotDto> slots = prices.forDay(d).stream()
                .map(s -> new PriceSlotDto(s.start(), s.end(), s.price(), s.level()))
                .toList();
        Instant dayStart = d.atStartOfDay(clock.getZone()).toInstant();
        List<RemoteSession> energy = sessions.overlapping(dayStart, d.plusDays(1).atStartOfDay(clock.getZone()).toInstant())
                .stream().filter(session -> session.kind().isEnergy()).toList();
        SellingProperties.Morning morning = sellingProperties.morning();
        return new PricesDto(d, slots, selling.forDay(d), charging.forDay(d), energy, sellingProperties.searchFrom(), sellingProperties.searchTo(),
                sellingProperties.minPrice(),
                morning.enabled() ? morning.searchFrom() : null, morning.enabled() ? morning.searchTo() : null,
                morning.enabled() ? morning.minPrice() : null,
                exportProperties.price().closeBelow(), exportProperties.price().openAt(),
                exportProperties.activeFrom(), exportProperties.activeTo(), prices.secondSupplyPrice());
    }

    // ------------------------------------------------------------------ weather

    public record WeatherHourDto(Instant hour, double quality, String weather, String label, Double cloudCover,
                                 Double temperature, boolean past) {
    }

    public record WeatherDto(LocalDate day, List<WeatherHourDto> hours, double sunnyThreshold, double stormThreshold,
                             double stormClearThreshold, boolean configured) {
    }

    @GetMapping("/weather")
    public WeatherDto weather(@RequestParam(required = false) LocalDate day,
                              @RequestParam(defaultValue = "1") int days) {
        LocalDate d = day == null ? LocalDate.now(clock) : day;
        Instant from = d.atStartOfDay(clock.getZone()).toInstant();
        Instant to = d.plusDays(Math.max(1, Math.min(days, 3))).atStartOfDay(clock.getZone()).toInstant();
        Instant currentHour = clock.instant().truncatedTo(ChronoUnit.HOURS);

        List<WeatherHourDto> hours = weather.between(from, to).stream()
                .map(h -> new WeatherHourDto(h.hour(), h.quality(), h.weather(), WeatherType.parse(h.weather()).label(),
                        h.cloudCover(), h.temperature(), h.hour().isBefore(currentHour)))
                .toList();

        return new WeatherDto(d, hours, weatherModeProperties.cloudyThreshold(), weatherModeProperties.stormThreshold(),
                weatherModeProperties.stormClearThreshold(), weather.isConfigured());
    }

    // ------------------------------------------------------------------ timeline

    public record ModeSegment(Instant from, Instant to, WorkMode mode, String label, String origin) {
    }

    public record SupplySegment(Instant from, Instant to, SupplyState state) {
    }

    /**
     * @param modes    the persistent work mode through the day
     * @param windows  mode windows (remote control) on top of it
     * @param sessions selling and charging sessions
     */
    public record TimelineDto(LocalDate day, Instant dayStart, Instant dayEnd, Instant now, List<ModeSegment> modes,
                              List<ModeSegment> windows, List<SupplySegment> supply, boolean supplyFixed,
                              List<RemoteSession> sessions, WorkMode liveMode, boolean liveModeMismatch) {
    }

    @GetMapping("/timeline")
    public TimelineDto timeline(@RequestParam(required = false) LocalDate day) {
        LocalDate d = day == null ? LocalDate.now(clock) : day;
        Instant start = d.atStartOfDay(clock.getZone()).toInstant();
        Instant end = d.plusDays(1).atStartOfDay(clock.getZone()).toInstant();
        Instant now = clock.instant();
        Instant until = now.isBefore(end) ? now : end;

        List<ModeSegment> modes = new ArrayList<>();
        Optional<ModeChange> before = modeChanges.lastBefore(start);
        WorkMode mode = before.map(ModeChange::to).orElse(null);
        String origin = before.map(ModeChange::origin).orElse(null);
        Instant segmentStart = start;

        for (ModeChange change : modeChanges.between(start, end)) {
            if (mode != null && change.ts().isAfter(segmentStart)) {
                modes.add(new ModeSegment(segmentStart, change.ts(), mode, Labels.mode(mode), origin));
            } else if (mode == null && change.from() != null && change.ts().isAfter(segmentStart)) {
                modes.add(new ModeSegment(segmentStart, change.ts(), change.from(), Labels.mode(change.from()), null));
            }
            mode = change.to();
            origin = change.origin();
            segmentStart = change.ts();
        }
        if (mode != null && until.isAfter(segmentStart)) {
            modes.add(new ModeSegment(segmentStart, until, mode, Labels.mode(mode), origin));
        }

        List<SupplySegment> supplySegments = new ArrayList<>();
        if (!supply.isFixed()) {
            SupplyState state = supply.lastBefore(start).map(SupplyService.SupplyChange::state).orElse(null);
            Instant from = start;
            for (SupplyService.SupplyChange change : supply.between(start, end)) {
                if (state != null && change.ts().isAfter(from)) {
                    supplySegments.add(new SupplySegment(from, change.ts(), state));
                }
                state = change.state();
                from = change.ts();
            }
            if (state != null && until.isAfter(from)) {
                supplySegments.add(new SupplySegment(from, until, state));
            }
        }

        WorkMode live = d.equals(LocalDate.now(clock)) ? inverter.latest().workMode() : null;
        boolean mismatch = live != null && mode != null && live != mode && !Boolean.TRUE.equals(inverter.latest().remoteControl());

        List<RemoteSession> overlapping = sessions.overlapping(start, end);
        List<ModeSegment> windows = overlapping.stream()
                .filter(RemoteSession::isModeWindow)
                .map(w -> {
                    Instant to = w.endedAt() != null ? w.endedAt() : w.endsAt() != null ? w.endsAt() : until;
                    if (w.isActive() && to.isAfter(until)) {
                        to = until;
                    }
                    return new ModeSegment(w.startedAt().isBefore(start) ? start : w.startedAt(),
                            to.isAfter(end) ? end : to, w.mode(), Labels.mode(w.mode()), w.origin());
                })
                .filter(w -> w.to().isAfter(w.from()))
                .toList();

        return new TimelineDto(d, start, end, now, modes, windows, supplySegments, supply.isFixed(),
                overlapping.stream().filter(session -> session.kind().isEnergy()).toList(), live, mismatch);
    }

    // ------------------------------------------------------------------ activity

    @GetMapping("/actions")
    public List<ActionEntry> actions(@RequestParam(required = false) LocalDate day,
                                     @RequestParam(defaultValue = "false") boolean all,
                                     @RequestParam(defaultValue = "false") boolean onlyChanges,
                                     @RequestParam(defaultValue = "20") int limit) {
        Instant from;
        Instant to;
        if (all) {
            from = Instant.EPOCH;
            to = clock.instant().plusSeconds(1);
        } else {
            LocalDate d = day == null ? LocalDate.now(clock) : day;
            from = d.atStartOfDay(clock.getZone()).toInstant();
            to = d.plusDays(1).atStartOfDay(clock.getZone()).toInstant();
        }
        return actions.between(from, to, onlyChanges, Math.max(1, Math.min(limit, 500)));
    }

    // ------------------------------------------------------------------ plan

    public record PlanDto(LocalDate day, Instant now, List<PlannedAction> planned, List<ActionEntry> executed) {
    }

    @GetMapping("/plan")
    public PlanDto plan(@RequestParam(required = false) LocalDate day) {
        LocalDate d = day == null ? LocalDate.now(clock) : day;
        List<PlannedAction> planned = java.util.stream.Stream.concat(
                        modules.stream().filter(AutomationModule::isEnabled).flatMap(module -> module.plannedActions(d).stream()),
                        charging.plannedActions(d).stream())
                .sorted(Comparator.comparing(PlannedAction::at))
                .toList();

        Instant from = d.atStartOfDay(clock.getZone()).toInstant();
        Instant to = d.plusDays(1).atStartOfDay(clock.getZone()).toInstant();
        return new PlanDto(d, clock.instant(), planned, actions.between(from, to, true, 500));
    }

    // ------------------------------------------------------------------ statistics

    /**
     * @param anomalies       odd behaviour of the battery, oldest first
     * @param battery         the capacity each checked day's charging and discharging implied
     * @param batteryCapacity the nominal capacity, kWh
     * @param checksEnabled   whether the days are checked at all
     */
    public record StatsDto(LocalDate from, LocalDate to, List<DailyStats> days, String currency, List<Anomaly> anomalies,
                           List<AnomalyService.BatteryDay> battery, double batteryCapacity, boolean checksEnabled,
                           List<ActionLog.Failure> failures) {
    }

    @GetMapping("/stats/daily")
    public StatsDto daily(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        LocalDate end = to == null ? LocalDate.now(clock) : to;
        LocalDate start = from == null ? end.minusDays(29) : from;
        return new StatsDto(start, end, stats.between(start, end), dashboard.currency(), anomalies.between(start, end),
                anomalies.capacities(start, end), anomalies.batteryCapacity(), anomalies.isEnabled(), actions.failures(start, end));
    }

    public record StatsDayDto(List<StatsService.Sample> samples, List<Anomaly> anomalies) {
    }

    @GetMapping("/stats/day")
    public StatsDayDto statsDay(@RequestParam(required = false) LocalDate day) {
        LocalDate d = day == null ? LocalDate.now(clock) : day;
        return new StatsDayDto(samples(d), anomalies.between(d, d));
    }

    @GetMapping("/stats/samples")
    public List<StatsService.Sample> samples(@RequestParam(required = false) LocalDate day) {
        LocalDate d = day == null ? LocalDate.now(clock) : day;
        return stats.samples(d.atStartOfDay(clock.getZone()).toInstant(),
                d.plusDays(1).atStartOfDay(clock.getZone()).toInstant(), 288);
    }
}
