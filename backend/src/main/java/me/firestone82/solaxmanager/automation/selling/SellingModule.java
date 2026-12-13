package me.firestone82.solaxmanager.automation.selling;

import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import me.firestone82.solaxmanager.automation.charging.ChargingPlan;
import me.firestone82.solaxmanager.automation.charging.ChargingService;
import me.firestone82.solaxmanager.automation.core.AbstractModule;
import me.firestone82.solaxmanager.automation.core.ModuleStateService;
import me.firestone82.solaxmanager.automation.core.PlannedAction;
import me.firestone82.solaxmanager.automation.export.ExportProperties;
import me.firestone82.solaxmanager.common.Numbers;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.gpio.SupplyChangedEvent;
import me.firestone82.solaxmanager.gpio.SupplyService;
import me.firestone82.solaxmanager.inverter.control.ControlResult;
import me.firestone82.solaxmanager.inverter.control.InverterService;
import me.firestone82.solaxmanager.inverter.control.RemoteControlService;
import me.firestone82.solaxmanager.inverter.control.RemoteSession;
import me.firestone82.solaxmanager.inverter.control.RemoteSessionEndedEvent;
import me.firestone82.solaxmanager.prices.PriceService;
import me.firestone82.solaxmanager.prices.PriceSlot;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

/**
 * Grid selling: plans the day's window once the prices are published, starts it as a remote
 * control discharge and watches the reserve while it runs. Windows can also be planned,
 * replanned or cancelled from the dashboard.
 * <p>
 * The morning sale is the second automatic window: planned after midnight, it looks for a peak
 * in the morning search window and only when that reaches its own minimum price arms a grid
 * charge for the night and the sale after it. Both happen only on the metered supply.
 */
@Component
public class SellingModule extends AbstractModule {

    public static final String ID = Origin.SELLING;

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final Duration MAX_MANUAL_WINDOW = Duration.ofHours(12);
    /** Percent below the floor past which a single reading is not believed (a check loses ~1.5 % at most). */
    private static final int IMPLAUSIBLE_DROP = 10;

    private final SellingProperties properties;
    private final ExportProperties exportProperties;
    private final PriceService prices;
    private final InverterService inverter;
    private final RemoteControlService remote;
    private final SupplyService supply;
    private final ChargingService charging;
    private final SellingPlanRepository plans;
    private final TaskScheduler scheduler;

    private final Map<Long, ScheduledFuture<?>> timers = new ConcurrentHashMap<>();

    /** A charge read far below the floor at the last check, waiting for the next one to confirm it. */
    private volatile Integer suspectSoc;

    public SellingModule(SellingProperties properties, ExportProperties exportProperties, PriceService prices,
                         InverterService inverter, RemoteControlService remote, SupplyService supply,
                         ChargingService charging, SellingPlanRepository plans, TaskScheduler scheduler,
                         ModuleStateService moduleState, ActionLog actions, Clock clock) {
        super(moduleState, actions, clock);
        this.properties = properties;
        this.exportProperties = exportProperties;
        this.prices = prices;
        this.inverter = inverter;
        this.remote = remote;
        this.supply = supply;
        this.charging = charging;
        this.plans = plans;
        this.scheduler = scheduler;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "Prodej do sítě";
    }

    @Override
    public String description() {
        return properties.morning().enabled()
                ? "Najde nejdražší večerní okno a prodá do něj baterii dálkovým řízením až na rezervu. Je-li ranní špička dost drahá, "
                + "baterii v noci nabije ze sítě a prodá ji i ráno."
                : "Najde nejdražší večerní okno a prodá do něj baterii dálkovým řízením až na rezervu.";
    }

    @Override
    protected boolean configuredEnabled() {
        return properties.enabled();
    }

    // ------------------------------------------------------------------ planning

    @Scheduled(cron = "${automation.selling.plan-cron}", zone = "${app.zone}")
    public void scheduledPlan() {
        run("Plánování prodeje", () -> planToday(false));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        Instant now = clock.instant();

        for (SellingPlan plan : plans.open()) {
            if (plan.state() == SellingPlan.State.RUNNING) {
                boolean sessionRunning = remote.active()
                        .filter(session -> ID.equals(session.origin()) && session.isDischarge())
                        .isPresent();
                if (!sessionRunning) {
                    plans.updateState(plan.id(), SellingPlan.State.DONE, null);
                }
            } else if (plan.end().isAfter(now)) {
                arm(plan);
            } else {
                plans.updateState(plan.id(), SellingPlan.State.SKIPPED, "okno uplynulo během restartu aplikace");
            }
        }

        // Started after today's planning time without a plan - plan now.
        ZonedDateTime planTime = nextPlanTime(today().atStartOfDay(clock.getZone()).minusSeconds(1));
        if (planTime != null && !now.isBefore(planTime.toInstant()) && ofKind(today(), SellingPlan.Kind.EVENING).isEmpty()) {
            run("Plánování prodeje po startu", () -> planToday(false));
        }

        SellingProperties.Morning morning = properties.morning();
        if (morning.enabled()) {
            ZonedDateTime morningPlanTime = nextMorningPlanTime(today().atStartOfDay(clock.getZone()).minusSeconds(1));
            Instant morningEnd = morning.searchToTime().on(today(), clock.getZone()).toInstant();
            if (morningPlanTime != null && morningPlanTime.toLocalDate().equals(today())
                    && !now.isBefore(morningPlanTime.toInstant()) && now.isBefore(morningEnd)
                    && ofKind(today(), SellingPlan.Kind.MORNING).isEmpty()) {
                run("Plánování ranního prodeje po startu", () -> planMorning(false));
            }
        }
    }

    private List<SellingPlan> ofKind(LocalDate day, SellingPlan.Kind kind) {
        return plans.forDay(day).stream().filter(plan -> plan.kind() == kind).toList();
    }

    /**
     * Plans today's window from the remaining part of the search window.
     *
     * @param replan replace an armed automatic plan
     */
    public synchronized SellingPlan planToday(boolean replan) {
        LocalDate day = today();
        Instant now = clock.instant();

        Optional<SellingPlan> open = ofKind(day, SellingPlan.Kind.EVENING).stream().filter(SellingPlan::isOpen).reduce((a, b) -> b);
        if (open.isPresent()) {
            if (!replan || open.get().state() == SellingPlan.State.RUNNING) {
                return open.get();
            }
            cancelPlan(open.get(), "nahrazeno novým plánem");
        }

        Instant searchFrom = properties.searchFromTime().on(day, clock.getZone()).toInstant();
        Instant searchTo = properties.searchToTime().on(day, clock.getZone()).toInstant();

        if (!supply.isMetered()) {
            return reject(SellingPlan.Kind.EVENING, day, searchFrom, searchTo, null, "připojeno na druhou přípojku - výkup "
                    + Numbers.fmt(prices.secondSupplyPrice()) + " Kč/kWh je pod minimem " + Numbers.fmt(properties.minPrice()));
        }

        if (prices.between(searchFrom, searchTo).isEmpty()) {
            prices.refresh();
        }

        List<PriceSlot> slots = prices.between(searchFrom, searchTo).stream()
                .filter(slot -> !slot.start().isBefore(now))
                .toList();

        Integer soc = inverter.currentBatterySoc().orElse(null);
        SellingPlanner.Plan result = SellingPlanner.plan(properties, slots, soc, exportProperties.power().maximum(), clock.getZone());

        if (!result.armed()) {
            return reject(SellingPlan.Kind.EVENING, day, searchFrom, searchTo, result.peak(), result.reason());
        }

        SellingPlan plan = plans.insert(day, result.start(), result.end(), result.peak().start(), result.peak().price(),
                result.averagePrice(), properties.dischargePower(), result.expectedKwh(), result.expectedRevenue(),
                false, SellingPlan.State.ARMED, result.reason());

        actions.changed(ID, ActionType.SELL_PLAN, "Naplánován prodej " + window(plan), result.reason());
        arm(plan);
        return plan;
    }

    @Scheduled(cron = "${automation.selling.morning.plan-cron}", zone = "${app.zone}")
    public void scheduledMorningPlan() {
        if (properties.morning().enabled()) {
            run("Plánování ranního prodeje", () -> planMorning(false));
        }
    }

    /**
     * Plans today's morning sale and the night charge it needs. Nothing is bought unless the
     * morning peak reaches the morning minimum price.
     *
     * @param replan replace an armed morning plan
     */
    public SellingPlan planMorning(boolean replan) {
        return planMorning(today(), replan);
    }

    synchronized SellingPlan planMorning(LocalDate day, boolean replan) {
        SellingProperties.Morning morning = properties.morning();
        Instant now = clock.instant();

        Optional<SellingPlan> open = ofKind(day, SellingPlan.Kind.MORNING).stream().filter(SellingPlan::isOpen).reduce((a, b) -> b);
        if (open.isPresent()) {
            if (!replan || open.get().state() == SellingPlan.State.RUNNING) {
                return open.get();
            }
            cancelPlan(open.get(), "nahrazeno novým plánem");
            charging.cancelFrom(ID, "ranní prodej přeplánován");
        }

        Instant searchFrom = morning.searchFromTime().on(day, clock.getZone()).toInstant();
        Instant searchTo = morning.searchToTime().on(day, clock.getZone()).toInstant();

        if (!searchTo.isAfter(now)) {
            return reject(SellingPlan.Kind.MORNING, day, searchFrom, searchTo, null, "ranní okno už uplynulo");
        }

        if (!supply.isMetered()) {
            return reject(SellingPlan.Kind.MORNING, day, searchFrom, searchTo, null,
                    "připojeno na druhou přípojku - ráno se nenakupuje ani neprodává");
        }

        if (prices.between(searchFrom, searchTo).isEmpty()) {
            prices.refresh();
        }

        List<PriceSlot> slots = prices.between(searchFrom, searchTo).stream()
                .filter(slot -> !slot.start().isBefore(now))
                .toList();

        Instant chargeFrom = morning.chargeFromTime().on(day, clock.getZone()).toInstant();
        Instant chargeTo = morning.chargeToTime().on(day, clock.getZone()).toInstant();
        boolean chargeAhead = chargeTo.isAfter(now);

        // The battery is sized for the sale by what it will have after the night charge.
        Integer soc = inverter.currentBatterySoc().orElse(null);
        Integer planningSoc = chargeAhead ? Math.max(morning.chargeTarget(), soc == null ? 0 : soc) : soc;
        SellingPlanner.Plan result = SellingPlanner.plan(properties, morning.minPrice(), slots, planningSoc,
                exportProperties.power().maximum(), clock.getZone());

        if (!result.armed()) {
            return reject(SellingPlan.Kind.MORNING, day, searchFrom, searchTo, result.peak(), result.reason());
        }

        String chargeNote = armMorningCharge(chargeFrom, chargeTo, chargeAhead, soc);
        String reason = result.reason() + "; " + chargeNote;

        SellingPlan plan = plans.insert(day, result.start(), result.end(), result.peak().start(), result.peak().price(),
                result.averagePrice(), properties.dischargePower(), null, result.expectedKwh(), result.expectedRevenue(),
                false, SellingPlan.Kind.MORNING, SellingPlan.State.ARMED, reason);

        actions.changed(ID, ActionType.SELL_PLAN, "Naplánován ranní prodej " + window(plan), reason);
        arm(plan);
        return plan;
    }

    /** Arms the night charge before a morning sale; says what was done, for the plan's reason. */
    private String armMorningCharge(Instant from, Instant to, boolean ahead, Integer soc) {
        SellingProperties.Morning morning = properties.morning();
        String window = HH_MM.format(from.atZone(clock.getZone())) + "–" + HH_MM.format(to.atZone(clock.getZone()));

        if (!ahead) {
            return "nákup " + window + " už uplynul, prodává se z toho, co baterie má";
        }
        if (soc != null && soc >= morning.chargeTarget()) {
            return "baterie už má " + soc + " %, nenakupuje se";
        }
        boolean planned = charging.open().stream().anyMatch(plan -> !ID.equals(plan.origin()));
        if (planned) {
            return "nákup naplánovaný z nástěnky zůstává";
        }

        try {
            ChargingPlan plan = charging.arm(from, to, morning.chargePower(), morning.chargeTarget(), ID);
            return "nákup " + window + " do " + morning.chargeTarget() + " % při " + morning.chargePower() + " W"
                    + (plan.expectedCost() == null ? "" : ", odhad " + Numbers.fmt(plan.expectedCost()) + " Kč");
        } catch (IllegalArgumentException e) {
            actions.failed(ID, ActionType.CHARGE_PLAN, "Ranní nákup se nepodařilo naplánovat", e.getMessage());
            return "nákup se nepodařilo naplánovat: " + e.getMessage();
        }
    }

    private SellingPlan reject(SellingPlan.Kind kind, LocalDate day, Instant from, Instant to, PriceSlot peak, String reason) {
        SellingPlan plan = plans.insert(day, from, to, peak == null ? null : peak.start(), peak == null ? null : peak.price(),
                null, properties.dischargePower(), null, null, null, false, kind, SellingPlan.State.REJECTED, reason);
        actions.unchanged(ID, kind == SellingPlan.Kind.MORNING ? "Ráno se neprodává" : "Dnes se neprodává", reason);
        return plan;
    }

    /** A window planned by hand. The {@code min-battery} threshold does not apply, the reserve does. */
    public synchronized SellingPlan armManual(Instant start, Instant end) {
        return armManual(start, end, null, null);
    }

    /**
     * @param power   battery power for this window, W; {@code null} = configured discharge power
     * @param stopSoc stop selling at this charge, %; {@code null} or the reserve = sell down to the reserve
     */
    public synchronized SellingPlan armManual(Instant start, Instant end, Integer power, Integer stopSoc) {
        Instant now = clock.instant();

        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("Konec okna musí být po začátku");
        }
        if (!end.isAfter(now)) {
            throw new IllegalArgumentException("Okno už skončilo");
        }
        if (Duration.between(start, end).compareTo(MAX_MANUAL_WINDOW) > 0) {
            throw new IllegalArgumentException("Okno může být nejvýš " + MAX_MANUAL_WINDOW.toHours() + " hodin");
        }
        if (power != null && (power < 100 || power > 15_000)) {
            throw new IllegalArgumentException("Výkon musí být 100–15000 W");
        }
        int watts = power == null ? properties.dischargePower() : power;
        if (stopSoc != null && (stopSoc < properties.reserve() || stopSoc > 100)) {
            throw new IllegalArgumentException("Prodávat jde nejníž do rezervy " + properties.reserve() + " % (nejvýš 100 %)");
        }
        Integer stop = stopSoc == null || stopSoc == properties.reserve() ? null : stopSoc;

        plans.open().forEach(plan -> cancelPlan(plan, "nahrazeno ručním oknem"));

        Instant effectiveStart = start.isBefore(now) ? now : start;
        List<PriceSlot> slots = prices.between(effectiveStart.minus(Duration.ofMinutes(15)), end).stream()
                .filter(slot -> slot.end().isAfter(effectiveStart))
                .toList();
        Double average = slots.isEmpty() ? null : slots.stream().mapToDouble(PriceSlot::price).average().orElse(0);
        Optional<PriceSlot> peak = slots.stream().max((a, b) -> Double.compare(a.price(), b.price()));

        int floor = stop == null ? properties.reserve() : stop;
        Integer soc = inverter.currentBatterySoc().orElse(null);
        double hours = Duration.between(effectiveStart, end).toMillis() / 3_600_000.0;
        double byPower = Math.min(watts, exportProperties.power().maximum()) / 1000.0 * hours;
        Double kwh = soc == null ? null
                : Numbers.round2(Math.min(byPower, Math.max(0, soc - floor) / 100.0 * properties.batteryCapacity() * properties.efficiency()));
        Double revenue = kwh == null || average == null ? null : Numbers.round2(kwh * average);

        String reason = "ruční okno, do " + floor + " %" + (stop == null ? " (rezerva)" : "")
                + (average == null ? "" : ", průměrná cena " + Numbers.fmt(average) + " Kč/kWh")
                + (kwh == null ? "" : ", odhad " + Numbers.fmt(kwh) + " kWh");
        SellingPlan plan = plans.insert(effectiveStart.atZone(clock.getZone()).toLocalDate(), effectiveStart, end,
                peak.map(PriceSlot::start).orElse(null), peak.map(PriceSlot::price).orElse(null), average,
                watts, stop, kwh, revenue, true, SellingPlan.State.ARMED, reason);

        actions.changed(Origin.MANUAL, ActionType.SELL_PLAN, "Naplánován prodej " + window(plan), reason);
        arm(plan);
        return plan;
    }

    public synchronized Optional<SellingPlan> cancel(String origin) {
        List<SellingPlan> open = plans.open();
        open.forEach(plan -> cancelPlan(plan, "zrušeno z nástěnky"));
        if (!open.isEmpty()) {
            actions.changed(origin, ActionType.SELL_PLAN, "Prodej zrušen", window(open.getLast()));
        }
        if (open.stream().anyMatch(plan -> plan.kind() == SellingPlan.Kind.MORNING)) {
            charging.cancelFrom(ID, "ranní prodej zrušen");
        }
        return open.isEmpty() ? Optional.empty() : plans.findById(open.getLast().id());
    }

    private void cancelPlan(SellingPlan plan, String reason) {
        ScheduledFuture<?> timer = timers.remove(plan.id());
        if (timer != null) {
            timer.cancel(false);
        }

        // Closed before the session ends, so the session's end is not logged a second time.
        plans.updateState(plan.id(), SellingPlan.State.CANCELLED, reason);

        if (plan.state() == SellingPlan.State.RUNNING) {
            ControlResult result = remote.exit(ID, reason);
            if (!result.ok()) {
                actions.failed(ID, ActionType.SELL_END, "Prodej se nepodařilo ukončit", result.message());
            }
        }
    }

    // ------------------------------------------------------------------ running

    private void arm(SellingPlan plan) {
        Instant start = plan.start().isBefore(clock.instant()) ? clock.instant() : plan.start();
        ScheduledFuture<?> previous = timers.put(plan.id(),
                scheduler.schedule(() -> {
                    try {
                        startWindow(plan.id());
                    } catch (Exception e) {
                        log.error("[{}] starting the selling window failed", ID, e);
                        plans.updateState(plan.id(), SellingPlan.State.FAILED, e.getMessage());
                        actions.failed(ID, ActionType.SELL_START, "Zahájení prodeje selhalo", e.getMessage());
                    }
                }, start));
        if (previous != null) {
            previous.cancel(false);
        }
    }

    synchronized void startWindow(long planId) {
        timers.remove(planId);
        Optional<SellingPlan> found = plans.findById(planId);
        if (found.isEmpty() || found.get().state() != SellingPlan.State.ARMED) {
            return;
        }

        SellingPlan plan = found.get();
        Instant now = clock.instant();

        if (!plan.end().isAfter(now)) {
            skip(plan, "okno už uplynulo");
            return;
        }

        if (!plan.manual() && !isEnabled()) {
            skip(plan, "modul prodeje je vypnutý");
            return;
        }

        if (!supply.isMetered()) {
            skip(plan, "připojeno na druhou přípojku");
            return;
        }

        boolean holdingBackup = remote.active()
                .filter(RemoteSession::isModeWindow)
                .map(session -> session.mode() == me.firestone82.solaxmanager.inverter.model.WorkMode.BACKUP)
                .orElse(false);
        if (!plan.manual() && holdingBackup) {
            skip(plan, "hrozí bouřka - baterie drží zálohu");
            return;
        }

        Integer soc = inverter.currentBatterySoc().orElse(null);
        if (soc == null) {
            skip(plan, "nabití baterie není známé");
            return;
        }

        if (soc <= properties.reserve()) {
            skip(plan, "baterie " + soc + " % je na rezervě " + properties.reserve() + " %");
            return;
        }

        if (plan.stopSoc() != null && soc <= plan.stopSoc()) {
            skip(plan, "baterie " + soc + " % už je na zvolených " + plan.stopSoc() + " %");
            return;
        }

        if (!plan.manual() && soc < properties.minBattery()) {
            skip(plan, "baterie " + soc + " % je pod " + properties.minBattery() + " % potřebnými k prodeji");
            return;
        }

        // The export limit is what holds the meter at the allowed power while the battery
        // discharges above it.
        ControlResult limit = inverter.setExportLimit(exportProperties.power().maximum(), ID);
        if (!limit.ok()) {
            actions.failed(ID, ActionType.EXPORT_LIMIT, "Limit dodávky se nepodařilo otevřít", limit.message());
        }

        Duration duration = Duration.between(now, plan.end());
        RemoteControlService.StartResult started = remote.start(
                RemoteControlService.Request.discharge(plan.dischargePower(), duration), ID);

        if (!started.result().ok()) {
            plans.updateState(plan.id(), SellingPlan.State.FAILED, started.result().message());
            actions.failed(ID, ActionType.SELL_START, "Prodej se nepodařilo zahájit", started.result().message());
            return;
        }

        plans.updateState(plan.id(), SellingPlan.State.RUNNING, null);
        actions.changed(ID, ActionType.SELL_START, "Zahájen prodej " + window(plan),
                String.format("baterie %d %%, vybíjení %d W do %d %% - %s", soc, plan.dischargePower(),
                        floor(plan), started.result().message()));
    }

    private void skip(SellingPlan plan, String reason) {
        plans.updateState(plan.id(), SellingPlan.State.SKIPPED, reason);
        actions.unchanged(ID, "Prodej nezahájen " + window(plan), reason);
    }

    @EventListener
    public void onSessionEnded(RemoteSessionEndedEvent event) {
        if (!ID.equals(event.session().origin())) {
            return;
        }

        plans.open().stream()
                .filter(plan -> plan.state() == SellingPlan.State.RUNNING)
                .forEach(plan -> {
                    plans.updateState(plan.id(), SellingPlan.State.DONE, null);
                    actions.changed(ID, ActionType.SELL_END, "Prodej skončil " + window(plan), event.reason());
                });
    }

    /** Selling into the second supply is paid a fixed low price - a running sale stops, and so does buying for it. */
    @EventListener
    public synchronized void onSupplyChanged(SupplyChangedEvent event) {
        if (event.state().isMetered()) {
            return;
        }

        plans.open().forEach(plan -> {
            boolean wasRunning = plan.state() == SellingPlan.State.RUNNING;
            cancelPlan(plan, "přepnuto na druhou přípojku");
            if (wasRunning) {
                actions.changed(ID, ActionType.SELL_END, "Prodej ukončen " + window(plan), "přepnuto na druhou přípojku");
            }
        });
        // The night charge only pays off through the morning sale.
        charging.cancelFrom(ID, "přepnuto na druhou přípojku");
    }

    /** While a sale runs: the reserve, and a session that ended without telling anyone. */
    @Scheduled(cron = "${automation.selling.guard-cron}", zone = "${app.zone}")
    public void guard() {
        List<SellingPlan> running = plans.open().stream().filter(p -> p.state() == SellingPlan.State.RUNNING).toList();
        if (running.isEmpty()) {
            return;
        }

        Optional<RemoteSession> session = remote.active().filter(RemoteSession::isDischarge);
        if (session.isEmpty()) {
            running.forEach(plan -> plans.updateState(plan.id(), SellingPlan.State.DONE, "relace dálkového řízení skončila"));
            return;
        }

        SellingPlan plan = running.getFirst();
        int floor = floor(plan);
        Integer soc = inverter.currentBatterySoc().orElse(null);
        if (soc == null || soc > floor) {
            suspectSoc = null;
            return;
        }

        // Between two checks the battery loses a few percent at most: a reading far below the
        // floor is a glitch until the next check reads it too.
        if (soc < floor - IMPLAUSIBLE_DROP && suspectSoc == null) {
            suspectSoc = soc;
            actions.unchanged(ID, "Nepravděpodobné nabití baterie " + soc + " %",
                    "pod hranicí " + floor + " % - prodej pokračuje, ověří se při další kontrole");
            return;
        }
        suspectSoc = null;

        boolean reserve = floor == properties.reserve();
        String reason = reserve ? "dosažena rezerva " + floor + " %" : "dosaženo " + floor + " %";
        // Closed before the session ends, so the session's end is not logged a second time.
        plans.updateState(plan.id(), SellingPlan.State.DONE, reason);
        ControlResult result = remote.exit(ID, reason);
        actions.record(ID, ActionType.SELL_END, reserve ? "Prodej ukončen na rezervě" : "Prodej ukončen na " + floor + " %",
                "baterie " + soc + " % - " + result.message(), result.ok(), true);
    }

    /** Where a window stops selling: its own charge, never below the reserve. */
    private int floor(SellingPlan plan) {
        return plan.stopSoc() == null ? properties.reserve() : Math.max(plan.stopSoc(), properties.reserve());
    }

    public int reserve() {
        return properties.reserve();
    }

    // ------------------------------------------------------------------ queries

    /** Today's newest plan (armed, running, finished or the reason for not selling). */
    public Optional<SellingPlan> current() {
        Optional<SellingPlan> open = plans.open().stream().findFirst();
        if (open.isPresent()) {
            return open;
        }
        return plans.forDay(today()).stream().reduce((a, b) -> b);
    }

    public List<SellingPlan> forDay(LocalDate day) {
        return plans.forDay(day);
    }

    @Override
    public List<PlannedAction> plannedActions(LocalDate day) {
        List<PlannedAction> planned = new ArrayList<>();

        ZonedDateTime planTime = nextPlanTime(day.atStartOfDay(clock.getZone()).minusSeconds(1));
        if (planTime != null && planTime.toLocalDate().equals(day)) {
            planned.add(PlannedAction.at(ID, planTime.toInstant(), "Plánování prodeje",
                    "hledá okno " + properties.searchFrom() + "–" + properties.searchTo() + ", minimum " + Numbers.fmt(properties.minPrice()) + " Kč/kWh"));
        }

        SellingProperties.Morning morning = properties.morning();
        if (morning.enabled()) {
            ZonedDateTime morningPlanTime = nextMorningPlanTime(day.atStartOfDay(clock.getZone()).minusSeconds(1));
            if (morningPlanTime != null && morningPlanTime.toLocalDate().equals(day)) {
                planned.add(PlannedAction.at(ID, morningPlanTime.toInstant(), "Plánování ranního prodeje",
                        "hledá okno " + morning.searchFrom() + "–" + morning.searchTo() + ", minimum " + Numbers.fmt(morning.minPrice())
                                + " Kč/kWh; nákup " + morning.chargeFrom() + "–" + morning.chargeTo()));
            }
        }

        plans.forDay(day).stream()
                .filter(plan -> plan.state() != SellingPlan.State.REJECTED)
                .forEach(plan -> PlannedAction.window(ID, plan.start(), plan.end(), plan.updatedAt(),
                                plan.state() == SellingPlan.State.DONE, plan.state() == SellingPlan.State.CANCELLED,
                                label(plan) + " – " + stateLabel(plan.state()), plan.reason())
                        .ifPresent(planned::add));

        return planned;
    }

    @Override
    public List<Fact> facts() {
        return List.of(
                new Fact("Plánování", "denně v " + planTimeLabel()),
                new Fact("Hledané okno", properties.searchFrom() + "–" + properties.searchTo()),
                new Fact("Minimální cena", Numbers.fmt(properties.minPrice()) + " Kč/kWh"),
                new Fact("Plató", "do " + Numbers.fmt(properties.priceTolerance()) + " Kč pod špičkou"),
                new Fact("Baterie pro prodej", "od " + properties.minBattery() + " %"),
                new Fact("Rezerva", properties.reserve() + " %"),
                new Fact("Vybíjecí výkon", properties.dischargePower() + " W"),
                new Fact("Do sítě nejvýš", exportProperties.power().maximum() + " W"),
                new Fact("Baterie", Numbers.fmt1(properties.batteryCapacity()) + " kWh, účinnost " + Numbers.fmt(properties.efficiency())),
                new Fact("Ranní prodej", morningLabel()));
    }

    private String morningLabel() {
        SellingProperties.Morning morning = properties.morning();
        if (!morning.enabled()) {
            return "vypnutý";
        }
        return "plán v " + HH_MM.format(nextMorningPlanTime(today().atStartOfDay(clock.getZone()).minusSeconds(1)))
                + ", nákup " + morning.chargeFrom() + "–" + morning.chargeTo() + " do " + morning.chargeTarget() + " %, prodej "
                + morning.searchFrom() + "–" + morning.searchTo() + " od " + Numbers.fmt(morning.minPrice()) + " Kč/kWh";
    }

    private static String label(SellingPlan plan) {
        if (plan.manual()) {
            return "Ruční prodej";
        }
        return plan.kind() == SellingPlan.Kind.MORNING ? "Ranní prodej" : "Prodej";
    }

    @Override
    public List<Table> tables() {
        List<List<String>> rows = plans.forDay(today()).stream()
                .map(plan -> List.of(
                        plan.state() == SellingPlan.State.REJECTED ? "–" : window(plan),
                        stateLabel(plan.state()) + (plan.manual() ? " (ručně)" : plan.kind() == SellingPlan.Kind.MORNING ? " (ráno)" : ""),
                        plan.averagePrice() == null ? "–" : Numbers.fmt(plan.averagePrice()) + " Kč/kWh",
                        plan.expectedRevenue() == null ? "–" : Numbers.fmt(plan.expectedRevenue()) + " Kč",
                        plan.reason() == null ? "" : plan.reason()))
                .toList();
        return List.of(new Table("Dnešní plány", List.of("Okno", "Stav", "Průměr", "Odhad", "Důvod"), rows,
                rows.isEmpty() ? "Dnes zatím nic – automatický plán vzniká v " + planTimeLabel() + "." : null));
    }

    private static String stateLabel(SellingPlan.State state) {
        return switch (state) {
            case ARMED -> "naplánováno";
            case RUNNING -> "prodává";
            case DONE -> "dokončeno";
            case CANCELLED -> "zrušeno";
            case SKIPPED -> "nezahájeno";
            case FAILED -> "selhalo";
            case REJECTED -> "neprodává se";
        };
    }

    /** When the automatic planning runs next. */
    public Instant nextPlanning() {
        ZonedDateTime next = nextPlanTime(ZonedDateTime.now(clock));
        if (properties.morning().enabled()) {
            ZonedDateTime morning = nextMorningPlanTime(ZonedDateTime.now(clock));
            if (morning != null && (next == null || morning.isBefore(next))) {
                next = morning;
            }
        }
        return next == null ? null : next.toInstant();
    }

    public int dischargePower() {
        return properties.dischargePower();
    }

    private String planTimeLabel() {
        ZonedDateTime next = nextPlanTime(today().atStartOfDay(clock.getZone()).minusSeconds(1));
        return next == null ? properties.planCron() : HH_MM.format(next);
    }

    private ZonedDateTime nextPlanTime(ZonedDateTime after) {
        return CronExpression.parse(properties.planCron()).next(after);
    }

    private ZonedDateTime nextMorningPlanTime(ZonedDateTime after) {
        return CronExpression.parse(properties.morning().planCron()).next(after);
    }

    private String window(SellingPlan plan) {
        return HH_MM.format(plan.start().atZone(clock.getZone())) + "–" + HH_MM.format(plan.end().atZone(clock.getZone()));
    }
}
