package me.firestone82.solaxmanager.automation.export;

import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import me.firestone82.solaxmanager.automation.core.AbstractModule;
import me.firestone82.solaxmanager.automation.core.ModuleStateService;
import me.firestone82.solaxmanager.automation.core.PlannedAction;
import me.firestone82.solaxmanager.common.Numbers;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.common.TimeOfDay;
import me.firestone82.solaxmanager.gpio.SupplyChangedEvent;
import me.firestone82.solaxmanager.gpio.SupplyService;
import me.firestone82.solaxmanager.inverter.control.ControlResult;
import me.firestone82.solaxmanager.inverter.control.InverterService;
import me.firestone82.solaxmanager.inverter.control.RemoteControlService;
import me.firestone82.solaxmanager.inverter.control.RemoteSession;
import me.firestone82.solaxmanager.prices.PriceService;
import me.firestone82.solaxmanager.prices.PriceSlot;
import me.firestone82.solaxmanager.weather.WeatherService;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Export limit: every quarter hour (when the price changes) and on every flip of the supply
 * switch.
 */
@Component
public class ExportLimitModule extends AbstractModule {

    public static final String ID = Origin.EXPORT;

    private final ExportProperties properties;
    private final InverterService inverter;
    private final RemoteControlService remote;
    private final PriceService prices;
    private final WeatherService weather;
    private final SupplyService supply;

    public ExportLimitModule(ExportProperties properties, InverterService inverter, RemoteControlService remote,
                             PriceService prices, WeatherService weather, SupplyService supply,
                             ModuleStateService moduleState, ActionLog actions, Clock clock) {
        super(moduleState, actions, clock);
        this.properties = properties;
        this.inverter = inverter;
        this.remote = remote;
        this.prices = prices;
        this.weather = weather;
        this.supply = supply;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "Limit dodávky";
    }

    @Override
    public String description() {
        return "Každou čtvrthodinu: při nízké ceně do měřené sítě uzavře dodávku (s hysterezí), "
                + "v poledne za slunečna ji přiškrtí.";
    }

    @Override
    protected boolean configuredEnabled() {
        return properties.enabled();
    }

    @Scheduled(cron = "${automation.export.cron}", zone = "${app.zone}")
    public void scheduledCheck() {
        run("Kontrola limitu dodávky", this::check);
    }

    @Async
    @EventListener
    public void onSupplyChanged(SupplyChangedEvent event) {
        run("Kontrola limitu dodávky po přepnutí přípojky", this::check);
    }

    public void check() {
        ZonedDateTime now = now();
        TimeOfDay time = TimeOfDay.of(now.toLocalTime());

        if (!ExportPolicy.isActive(properties, time)) {
            return;
        }

        Instant slotStart = prices.at(now.toInstant()).map(PriceSlot::start).orElse(now.toInstant());
        List<Double> upcoming = prices.between(slotStart,
                        slotStart.plus(Duration.ofMinutes(15L * Math.max(1, properties.price().openConfirmSlots()))))
                .stream().map(PriceSlot::price).toList();

        boolean discharging = remote.active().map(RemoteSession::isDischarge).orElse(false);
        Integer currentLimit = inverter.currentExportLimit().orElse(null);

        ExportProperties.Midday midday = properties.midday();
        ExportPolicy.Input input = new ExportPolicy.Input(
                time,
                supply.current(),
                currentLimit,
                upcoming,
                () -> weather.averageQuality(
                        TimeOfDay.of(midday.from()).on(now.toLocalDate(), clock.getZone()).toInstant(),
                        TimeOfDay.of(midday.to()).on(now.toLocalDate(), clock.getZone()).toInstant()).orElse(null),
                discharging);

        ExportPolicy.Decision decision = ExportPolicy.decide(properties, input);
        String detail = decision.detail() + "; přípojka: " + supply.current().label()
                + (currentLimit == null ? "" : "; nyní " + currentLimit + " W");

        if (decision.target() == null) {
            actions.unchanged(ID, decision.title(), detail);
            return;
        }

        ControlResult result = inverter.setExportLimit(decision.target(), ID);

        if (result.outcome() == ControlResult.Outcome.UNCHANGED) {
            actions.unchanged(ID, decision.title() + " (" + decision.target() + " W)", detail);
            return;
        }

        actions.record(ID, ActionType.EXPORT_LIMIT, decision.title() + " → " + decision.target() + " W",
                detail + " - " + result.message(), result.ok(), true);
    }

    @Override
    public List<PlannedAction> plannedActions(LocalDate day) {
        Instant from = properties.activeFromTime().on(day, clock.getZone()).toInstant();
        Instant to = properties.activeToTime().on(day, clock.getZone()).toInstant();
        ExportProperties.Midday midday = properties.midday();

        Optional<PlannedAction> middayAction = midday.enabled()
                ? Optional.of(PlannedAction.range(ID,
                TimeOfDay.of(midday.from()).on(day, clock.getZone()).toInstant(),
                TimeOfDay.of(midday.to()).on(day, clock.getZone()).toInstant(),
"Polední přiškrcení – snížený limit dodávky",
                "jen na druhé přípojce: když je předpověď slunečná (kvalita ≤ " + Numbers.fmt1(midday.maxQuality()) + "), otevřená dodávka se sníží z "
                        + properties.power().maximum() + " na " + properties.power().midday()
                        + " W, aby víc poledního přebytku šlo do baterie"))
                : Optional.empty();

        PlannedAction checks = PlannedAction.range(ID, from, to, "Kontrola každou čtvrthodinu",
                "pod " + Numbers.fmt(properties.price().closeBelow()) + " Kč/kWh uzavřít, otevřít od " + Numbers.fmt(properties.price().openAt()));

        return middayAction.map(m -> List.of(checks, m)).orElse(List.of(checks));
    }

    @Override
    public List<Fact> facts() {
        ExportProperties.Power power = properties.power();
        ExportProperties.Midday midday = properties.midday();
        return List.of(
                new Fact("Kontrola", "každou čtvrthodinu " + properties.activeFrom() + "–" + properties.activeTo()),
                new Fact("Otevřená dodávka", power.maximum() + " W"),
                new Fact("Uzavřená dodávka", power.minimum() + " W"),
                new Fact("Polední limit", midday.enabled() ? power.midday() + " W, " + midday.from() + "–" + midday.to() + ", jen druhá přípojka" : "vypnutý"),
                new Fact("Výkup do druhé přípojky", Numbers.fmt(prices.secondSupplyPrice()) + " Kč/kWh"));
    }

    @Override
    public List<Table> tables() {
        ExportProperties.Power power = properties.power();
        ExportProperties.Price p = properties.price();
        ExportProperties.Midday midday = properties.midday();
        return List.of(new Table("Rozhodování", List.of("Situace", "Limit"), List.of(
                List.of("Běží prodej baterie", power.maximum() + " W"),
                List.of("Měřená síť, cena pod " + Numbers.fmt(p.closeBelow()) + " Kč/kWh", power.minimum() + " W"),
                List.of("Uzavřeno, cena od " + Numbers.fmt(p.openAt()) + " Kč/kWh " + p.openConfirmSlots() + "× po sobě", power.maximum() + " W"),
                List.of("Cena mezi " + Numbers.fmt(p.closeBelow()) + " a " + Numbers.fmt(p.openAt()) + " Kč/kWh", "beze změny (hystereze)"),
                List.of("Druhá přípojka", power.maximum() + " W"),
                List.of("Druhá přípojka v poledne " + midday.from() + "–" + midday.to() + ", kvalita ≤ " + Numbers.fmt(midday.maxQuality()),
                        midday.enabled() ? power.midday() + " W" : "vypnuto")),
                "Mimo aktivní hodiny se limitem nehýbe. Zapisuje se jen při skutečné změně."));
    }
}
