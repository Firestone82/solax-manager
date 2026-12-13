package me.firestone82.solaxmanager.automation.charging;

import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import me.firestone82.solaxmanager.automation.core.PlannedAction;
import me.firestone82.solaxmanager.automation.selling.SellingPlan;
import me.firestone82.solaxmanager.automation.selling.SellingPlanRepository;
import me.firestone82.solaxmanager.automation.selling.SellingProperties;
import me.firestone82.solaxmanager.common.Numbers;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.inverter.control.ControlResult;
import me.firestone82.solaxmanager.inverter.control.InverterService;
import me.firestone82.solaxmanager.inverter.control.RemoteControlService;
import me.firestone82.solaxmanager.inverter.control.RemoteSession;
import me.firestone82.solaxmanager.inverter.control.RemoteSessionEndedEvent;
import me.firestone82.solaxmanager.prices.PriceService;
import me.firestone82.solaxmanager.prices.PriceSlot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

/**
 * Buying from the grid: a window planned on the dashboard in which the battery is charged by
 * remote control - from a given time to a given time, optionally only up to a target charge.
 * The counterpart of the selling window. Planned by hand (the cheapest window for a target is
 * only suggested, the user arms it), or by the morning sale, which needs the battery full.
 */
@Service
public class ChargingService {

    private static final Logger log = LoggerFactory.getLogger(ChargingService.class);

    public static final String ID = Origin.CHARGING;

    private static final Duration MAX_WINDOW = Duration.ofHours(12);
    private static final Duration SLOT = Duration.ofMinutes(15);
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final ChargingPlanRepository plans;
    private final SellingPlanRepository sellingPlans;
    private final SellingProperties battery;
    private final RemoteControlService remote;
    private final InverterService inverter;
    private final PriceService prices;
    private final ActionLog actions;
    private final TaskScheduler scheduler;
    private final Clock clock;
    private final int defaultPower;
    private final int maxPower;

    private final Map<Long, ScheduledFuture<?>> timers = new ConcurrentHashMap<>();

    public ChargingService(ChargingPlanRepository plans, SellingPlanRepository sellingPlans, SellingProperties battery,
                           RemoteControlService remote, InverterService inverter, PriceService prices, ActionLog actions,
                           TaskScheduler scheduler, Clock clock,
                           @Value("${automation.charging.default-power}") int defaultPower,
                           @Value("${automation.charging.max-power}") int maxPower) {
        this.plans = plans;
        this.sellingPlans = sellingPlans;
        this.battery = battery;
        this.remote = remote;
        this.inverter = inverter;
        this.prices = prices;
        this.actions = actions;
        this.scheduler = scheduler;
        this.clock = clock;
        this.defaultPower = defaultPower;
        this.maxPower = maxPower;
    }

    public int defaultPower() {
        return defaultPower;
    }

    public int maxPower() {
        return maxPower;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        Instant now = clock.instant();
        for (ChargingPlan plan : plans.open()) {
            if (plan.state() == ChargingPlan.State.RUNNING) {
                if (chargeSession().isEmpty()) {
                    plans.updateState(plan.id(), ChargingPlan.State.DONE, null);
                }
            } else if (plan.end().isAfter(now)) {
                arm(plan);
            } else {
                plans.updateState(plan.id(), ChargingPlan.State.SKIPPED, "okno uplynulo během restartu aplikace");
            }
        }
    }

    // ------------------------------------------------------------------ planning

    /**
     * Plans a charging window, replacing any open one.
     *
     * @param power     W, {@code null} = the configured default
     * @param targetSoc stop once the battery has this much, {@code null} = charge to the end of the window
     * @param origin    who plans it - stored with the window, so the morning sale can cancel its own
     */
    public synchronized ChargingPlan arm(Instant start, Instant end, Integer power, Integer targetSoc, String origin) {
        Instant now = clock.instant();
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("Konec okna musí být po začátku");
        }
        if (!end.isAfter(now)) {
            throw new IllegalArgumentException("Okno už skončilo");
        }
        if (Duration.between(start, end).compareTo(MAX_WINDOW) > 0) {
            throw new IllegalArgumentException("Okno může být nejvýš " + MAX_WINDOW.toHours() + " hodin");
        }
        int watts = power == null ? defaultPower : power;
        if (watts < 100 || watts > maxPower) {
            throw new IllegalArgumentException("Výkon musí být 100–" + maxPower + " W");
        }
        if (targetSoc != null && (targetSoc < 10 || targetSoc > 100)) {
            throw new IllegalArgumentException("Cílové nabití musí být 10–100 %");
        }

        Instant effectiveStart = start.isBefore(now) ? now : start;
        Optional<SellingPlan> clash = sellingPlans.open().stream()
                .filter(sale -> sale.start().isBefore(end) && sale.end().isAfter(effectiveStart))
                .findFirst();
        if (clash.isPresent()) {
            throw new IllegalArgumentException("Okno se překrývá s prodejem " + window(clash.get().start(), clash.get().end())
                    + " - nejdřív zruš prodej");
        }

        plans.open().forEach(plan -> cancelPlan(plan, "nahrazeno novým oknem"));

        Estimate estimate = estimate(effectiveStart, end, watts, targetSoc);
        ChargingPlan plan = plans.insert(effectiveStart.atZone(clock.getZone()).toLocalDate(), effectiveStart, end, watts,
                targetSoc, estimate.averagePrice(), estimate.kwh(), estimate.cost(), ChargingPlan.State.ARMED, estimate.reason(), origin);

        actions.changed(origin, ActionType.CHARGE_PLAN, "Naplánován nákup " + window(plan.start(), plan.end()), estimate.reason());
        arm(plan);
        return plan;
    }

    public synchronized Optional<ChargingPlan> cancel(String origin) {
        List<ChargingPlan> open = plans.open();
        open.forEach(plan -> cancelPlan(plan, "zrušeno z nástěnky"));
        if (!open.isEmpty()) {
            ChargingPlan last = open.getLast();
            actions.changed(origin, ActionType.CHARGE_PLAN, "Nákup zrušen", window(last.start(), last.end()));
            return plans.findById(last.id());
        }
        return Optional.empty();
    }

    /** Cancels the open windows planned by {@code origin}, leaving the others alone. */
    public synchronized List<ChargingPlan> cancelFrom(String origin, String reason) {
        List<ChargingPlan> open = plans.open().stream().filter(plan -> origin.equals(plan.origin())).toList();
        open.forEach(plan -> cancelPlan(plan, reason));
        if (!open.isEmpty()) {
            ChargingPlan last = open.getLast();
            actions.changed(origin, ActionType.CHARGE_PLAN, "Nákup zrušen " + window(last.start(), last.end()), reason);
        }
        return open;
    }

    public List<ChargingPlan> open() {
        return plans.open();
    }

    private void cancelPlan(ChargingPlan plan, String reason) {
        ScheduledFuture<?> timer = timers.remove(plan.id());
        if (timer != null) {
            timer.cancel(false);
        }
        // Closed before the session ends, so the session's end is not logged a second time.
        plans.updateState(plan.id(), ChargingPlan.State.CANCELLED, reason);
        if (plan.state() == ChargingPlan.State.RUNNING && chargeSession().isPresent()) {
            ControlResult result = remote.exit(ID, reason);
            if (!result.ok()) {
                actions.failed(ID, ActionType.CHARGE, "Nabíjení se nepodařilo ukončit", result.message());
            }
        }
    }

    // ------------------------------------------------------------------ running

    private void arm(ChargingPlan plan) {
        Instant start = plan.start().isBefore(clock.instant()) ? clock.instant() : plan.start();
        ScheduledFuture<?> previous = timers.put(plan.id(), scheduler.schedule(() -> {
            try {
                startWindow(plan.id());
            } catch (Exception e) {
                log.error("[{}] starting the charging window failed", ID, e);
                plans.updateState(plan.id(), ChargingPlan.State.FAILED, e.getMessage());
                actions.failed(ID, ActionType.CHARGE, "Zahájení nákupu selhalo", e.getMessage());
            }
        }, start));
        if (previous != null) {
            previous.cancel(false);
        }
    }

    synchronized void startWindow(long planId) {
        timers.remove(planId);
        Optional<ChargingPlan> found = plans.findById(planId);
        if (found.isEmpty() || found.get().state() != ChargingPlan.State.ARMED) {
            return;
        }
        ChargingPlan plan = found.get();
        Instant now = clock.instant();

        if (!plan.end().isAfter(now)) {
            skip(plan, "okno už uplynulo");
            return;
        }

        Integer soc = inverter.currentBatterySoc().orElse(null);
        if (plan.targetSoc() != null && soc != null && soc >= plan.targetSoc()) {
            skip(plan, "baterie už má " + soc + " % (cíl " + plan.targetSoc() + " %)");
            return;
        }

        RemoteControlService.StartResult started = remote.start(
                RemoteControlService.Request.charge(plan.power(), Duration.between(now, plan.end())), ID);
        if (!started.result().ok()) {
            plans.updateState(plan.id(), ChargingPlan.State.FAILED, started.result().message());
            actions.failed(ID, ActionType.CHARGE, "Nákup se nepodařilo zahájit", started.result().message());
            return;
        }

        plans.updateState(plan.id(), ChargingPlan.State.RUNNING, null);
        actions.changed(ID, ActionType.CHARGE, "Zahájen nákup " + window(plan.start(), plan.end()),
                String.format("baterie %s, nabíjení %d W%s - %s", soc == null ? "?" : soc + " %", plan.power(),
                        plan.targetSoc() == null ? "" : " do " + plan.targetSoc() + " %", started.result().message()));
    }

    private void skip(ChargingPlan plan, String reason) {
        plans.updateState(plan.id(), ChargingPlan.State.SKIPPED, reason);
        actions.unchanged(ID, "Nákup nezahájen " + window(plan.start(), plan.end()), reason);
    }

    @EventListener
    public void onSessionEnded(RemoteSessionEndedEvent event) {
        if (!ID.equals(event.session().origin())) {
            return;
        }
        plans.open().stream()
                .filter(plan -> plan.state() == ChargingPlan.State.RUNNING)
                .forEach(plan -> {
                    plans.updateState(plan.id(), ChargingPlan.State.DONE, null);
                    actions.changed(ID, ActionType.CHARGE, "Nákup skončil " + window(plan.start(), plan.end()), event.reason());
                });
    }

    /** While a window runs: the target charge, and a session that ended without telling anyone. */
    @Scheduled(fixedDelayString = "${solax.control.session-guard-interval}", initialDelayString = "PT30S")
    public void guard() {
        List<ChargingPlan> running = plans.open().stream().filter(p -> p.state() == ChargingPlan.State.RUNNING).toList();
        if (running.isEmpty()) {
            return;
        }
        if (chargeSession().isEmpty()) {
            running.forEach(plan -> plans.updateState(plan.id(), ChargingPlan.State.DONE, "relace dálkového řízení skončila"));
            return;
        }
        ChargingPlan plan = running.getFirst();
        if (plan.targetSoc() == null) {
            return;
        }
        inverter.currentBatterySoc().ifPresent(soc -> {
            if (soc >= plan.targetSoc()) {
                // Closed before the session ends, so the session's end is not logged a second time.
                plans.updateState(plan.id(), ChargingPlan.State.DONE, "dosaženo " + plan.targetSoc() + " %");
                ControlResult result = remote.exit(ID, "dosaženo " + plan.targetSoc() + " %");
                actions.record(ID, ActionType.CHARGE, "Nákup dokončen na " + plan.targetSoc() + " %",
                        "baterie " + soc + " % - " + result.message(), result.ok(), true);
            }
        });
    }

    private Optional<RemoteSession> chargeSession() {
        return remote.active().filter(session -> ID.equals(session.origin()) && session.kind().isEnergy() && !session.isDischarge());
    }

    // ------------------------------------------------------------------ estimates

    public record Estimate(Double averagePrice, Double kwh, Double cost, String reason) {
    }

    /** What a window buys and costs, at the spot prices known for it. */
    Estimate estimate(Instant start, Instant end, int watts, Integer targetSoc) {
        double hours = Duration.between(start, end).toMillis() / 3_600_000.0;
        double kwh = watts / 1000.0 * hours;
        Integer soc = inverter.currentBatterySoc().orElse(null);
        if (targetSoc != null && soc != null) {
            kwh = Math.min(kwh, neededKwh(soc, targetSoc));
        }

        List<PriceSlot> slots = prices.between(start.minus(SLOT), end).stream()
                .filter(slot -> slot.end().isAfter(start))
                .toList();
        Double average = slots.isEmpty() ? null : slots.stream().mapToDouble(PriceSlot::price).average().orElse(0);
        Double cost = average == null ? null : Numbers.round2(average * kwh);

        StringBuilder reason = new StringBuilder(String.format("%s kWh při %d W", Numbers.fmt(kwh), watts));
        if (targetSoc != null) {
            reason.append(", do ").append(targetSoc).append(" %");
        }
        if (average != null) {
            reason.append(", průměr ").append(Numbers.fmt(average)).append(" Kč/kWh, odhad ").append(Numbers.fmt(cost)).append(" Kč");
        }
        return new Estimate(average, Numbers.round2(kwh), cost, reason.toString());
    }

    /** Grid energy that brings the battery from {@code soc} to {@code target}, losses included. */
    double neededKwh(int soc, int target) {
        return Math.max(0, target - soc) / 100.0 * battery.batteryCapacity() / battery.efficiency();
    }

    public record Suggestion(Instant start, Instant end, double averagePrice, double kwh, double cost, String reason) {
    }

    /**
     * The cheapest run of whole quarter hours still ahead that charges the battery to {@code targetSoc}
     * at {@code watts}, over the prices published so far.
     */
    public Optional<Suggestion> suggest(int targetSoc, Integer power) {
        int watts = power == null ? defaultPower : power;
        Instant now = clock.instant();
        Integer soc = inverter.currentBatterySoc().orElse(null);
        if (soc == null || soc >= targetSoc || watts <= 0) {
            return Optional.empty();
        }
        double kwh = neededKwh(soc, targetSoc);
        double perSlot = watts / 1000.0 * SLOT.toMinutes() / 60.0;
        int count = Math.max(1, (int) Math.ceil(kwh / perSlot));

        List<PriceSlot> ahead = prices.between(now, now.plus(Duration.ofDays(2))).stream()
                .filter(slot -> !slot.start().isBefore(now.truncatedTo(java.time.temporal.ChronoUnit.MINUTES).minus(SLOT))
                        && slot.end().isAfter(now))
                .sorted(Comparator.comparing(PriceSlot::start))
                .toList();
        if (ahead.size() < count) {
            return Optional.empty();
        }

        int best = -1;
        double bestSum = Double.MAX_VALUE;
        for (int i = 0; i + count <= ahead.size(); i++) {
            List<PriceSlot> run = ahead.subList(i, i + count);
            boolean contiguous = true;
            for (int j = 1; j < run.size(); j++) {
                if (!run.get(j).start().equals(run.get(j - 1).end())) {
                    contiguous = false;
                    break;
                }
            }
            if (!contiguous) {
                continue;
            }
            double sum = run.stream().mapToDouble(PriceSlot::price).sum();
            if (sum < bestSum) {
                bestSum = sum;
                best = i;
            }
        }
        if (best < 0) {
            return Optional.empty();
        }
        List<PriceSlot> run = ahead.subList(best, best + count);
        Instant start = run.getFirst().start().isBefore(now) ? now : run.getFirst().start();
        double average = bestSum / count;
        double cost = Numbers.round2(average * kwh);
        String reason = String.format("baterie %d %% → %d %%: %s kWh, %s při %d W, průměr %s Kč/kWh",
                soc, targetSoc, Numbers.fmt(kwh), Numbers.quarters(count), watts, Numbers.fmt(average));
        return Optional.of(new Suggestion(start, run.getLast().end(), Numbers.round2(average), Numbers.round2(kwh), cost, reason));
    }

    // ------------------------------------------------------------------ queries

    /** The open window, else today's newest one. */
    public Optional<ChargingPlan> current() {
        Optional<ChargingPlan> open = plans.open().stream().findFirst();
        if (open.isPresent()) {
            return open;
        }
        return plans.forDay(LocalDate.now(clock)).stream().reduce((a, b) -> b);
    }

    public List<ChargingPlan> forDay(LocalDate day) {
        return plans.forDay(day);
    }

    public List<PlannedAction> plannedActions(LocalDate day) {
        return plans.forDay(day).stream()
                .flatMap(plan -> PlannedAction.window(ID, plan.start(), plan.end(), plan.updatedAt(),
                        plan.state() == ChargingPlan.State.DONE, plan.state() == ChargingPlan.State.CANCELLED,
                        "Nákup – " + stateLabel(plan.state()), plan.reason()).stream())
                .toList();
    }

    public static String stateLabel(ChargingPlan.State state) {
        return switch (state) {
            case ARMED -> "naplánováno";
            case RUNNING -> "probíhá";
            case DONE -> "hotovo";
            case CANCELLED -> "zrušeno";
            case SKIPPED -> "přeskočeno";
            case FAILED -> "selhalo";
        };
    }

    private String window(Instant start, Instant end) {
        return HH_MM.format(start.atZone(clock.getZone())) + "–" + HH_MM.format(end.atZone(clock.getZone()));
    }
}
