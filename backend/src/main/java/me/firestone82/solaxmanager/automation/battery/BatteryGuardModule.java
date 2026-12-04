package me.firestone82.solaxmanager.automation.battery;

import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import me.firestone82.solaxmanager.automation.core.AbstractModule;
import me.firestone82.solaxmanager.automation.core.ModuleStateService;
import me.firestone82.solaxmanager.automation.core.PlannedAction;
import me.firestone82.solaxmanager.common.Numbers;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.inverter.control.ControlResult;
import me.firestone82.solaxmanager.common.TimeOfDay;
import me.firestone82.solaxmanager.inverter.control.InverterService;
import me.firestone82.solaxmanager.inverter.control.ModeService;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import me.firestone82.solaxmanager.season.Season;
import me.firestone82.solaxmanager.season.SeasonService;
import me.firestone82.solaxmanager.weather.WeatherService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Battery charge guard: compares the measured state of charge with the season's checkpoints.
 * Behind schedule in FEED_IN_PRIORITY it moves to SELF_USE so the rest of the production goes
 * into the battery; ahead of schedule in SELF_USE, with sun still coming, it moves to
 * FEED_IN_PRIORITY so the surplus is sold instead of curtailed.
 */
@Component
public class BatteryGuardModule extends AbstractModule {

    public static final String ID = Origin.BATTERY;

    private final BatteryProperties properties;
    private final InverterService inverter;
    private final ModeService modes;
    private final WeatherService weather;
    private final SeasonService seasons;

    public BatteryGuardModule(BatteryProperties properties, InverterService inverter, ModeService modes,
                              WeatherService weather, SeasonService seasons, ModuleStateService moduleState,
                              ActionLog actions, Clock clock) {
        super(moduleState, actions, clock);
        this.properties = properties;
        this.inverter = inverter;
        this.modes = modes;
        this.weather = weather;
        this.seasons = seasons;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "Hlídač nabití baterie";
    }

    @Override
    public String description() {
        return "V kontrolních bodech porovná nabití baterie s plánem: pozadu → Vlastní spotřeba, "
                + "napřed a slunečno → Priorita dodávky.";
    }

    @Override
    protected boolean configuredEnabled() {
        return properties.enabled();
    }

    @Scheduled(cron = "${automation.battery.cron}", zone = "${app.zone}")
    public void scheduledCheck() {
        run("Kontrola nabití", this::check);
    }

    public void check() {
        ZonedDateTime now = now();
        LocalDate day = now.toLocalDate();
        Season season = seasons.seasonOf(day);
        int hour = now.getHour();

        if (!BatteryPolicy.isCheckpoint(properties, season, hour)) {
            return;
        }

        ModeService.Effective effective = modes.effective();
        if (effective.energy() != null) {
            actions.unchanged(ID, "Kontrola přeskočena", "běží prodej nebo nabíjení ze sítě");
            return;
        }

        Optional<Integer> soc = inverter.currentBatterySoc();
        Optional<WorkMode> mode = Optional.ofNullable(effective.mode());

        if (soc.isEmpty() || mode.isEmpty()) {
            actions.failed(ID, ActionType.CHECK, "Kontrola nabití selhala", "střídač nevrátil nabití nebo režim");
            return;
        }

        Instant from = now.toInstant();
        Instant to = from.plus(Duration.ofHours(properties.feedInWeather().lookAheadHours()));

        BatteryPolicy.Decision decision = BatteryPolicy.decide(properties, season, hour, seasons.isDayOff(day),
                soc.get(), mode.get(), () -> weather.averageQuality(from, to));

        ControlResult result = switch (decision.action()) {
            case NONE -> null;
            // Back to self use for the rest of the day.
            case TO_SELF_USE -> modes.apply(WorkMode.SELF_USE, null, ID, false);
            // Feed-in until the next self-use checkpoint looks again.
            case TO_FEED_IN -> modes.apply(WorkMode.FEED_IN_PRIORITY, feedInUntil(now, season), ID, false);
        };

        if (result == null) {
            actions.unchanged(ID, decision.title(), decision.detail());
            return;
        }

        actions.record(ID, ActionType.MODE_CHANGE, decision.title(),
                decision.detail() + " - " + result.message(), result.ok(), result.changed());
    }

    /** The next self-use checkpoint of the day, or {@code feed-in-window-end} after the last one. */
    Instant feedInUntil(ZonedDateTime now, Season season) {
        CronExpression cron = CronExpression.parse(properties.cron());
        Optional<Integer> next = properties.schedule(season).selfUseThresholds().keySet().stream()
                .filter(hour -> hour > now.getHour())
                .min(Integer::compare);

        if (next.isPresent()) {
            ZonedDateTime at = cron.next(now.toLocalDate().atTime(next.get(), 0).atZone(clock.getZone()).minusSeconds(1));
            if (at != null) {
                return at.toInstant();
            }
        }

        ZonedDateTime fallback = TimeOfDay.of(properties.feedInWindowEnd()).on(now.toLocalDate(), clock.getZone());
        return fallback.isAfter(now) ? fallback.toInstant() : now.plusHours(1).toInstant();
    }

    @Override
    public List<PlannedAction> plannedActions(LocalDate day) {
        Season season = seasons.seasonOf(day);
        BatteryProperties.Schedule schedule = properties.schedule(season);
        boolean dayOff = seasons.isDayOff(day);
        CronExpression cron = CronExpression.parse(properties.cron());

        Map<Integer, String> byHour = new TreeMap<>();
        schedule.selfUseThresholds().forEach((hour, base) -> byHour.merge(hour,
                "pozadu pod " + BatteryPolicy.selfUseTarget(properties, base, dayOff) + " % → Vlastní spotřeba",
                (a, b) -> a + "; " + b));
        schedule.feedInThresholds().forEach((hour, base) -> byHour.merge(hour,
                "napřed od " + BatteryPolicy.feedInTarget(properties, base) + " % → Priorita dodávky",
                (a, b) -> a + "; " + b));

        List<PlannedAction> planned = new ArrayList<>();
        byHour.forEach((hour, text) -> {
            ZonedDateTime at = cron.next(day.atTime(hour, 0).atZone(clock.getZone()).minusSeconds(1));
            if (at != null && at.getHour() == hour) {
                planned.add(PlannedAction.at(ID, at.toInstant(), "Kontrola nabití", text));
            }
        });
        return planned;
    }

    @Override
    public List<Fact> facts() {
        Season season = seasons.current();
        BatteryProperties.FeedInWeather weather = properties.feedInWeather();
        return List.of(
                new Fact("Platí teď", season == Season.SUMMER ? "letní plán" : "zimní plán"),
                new Fact("Léto", seasons.summerRange()),
                new Fact("Tolerance", properties.tolerance() + " %"),
                new Fact("Víkend a svátky", "+" + properties.weekendIncrease() + " % k cíli"),
                new Fact("Strop cíle", properties.targetCap() + " %"),
                new Fact("Kontrola slunečna", weather.enabled()
                        ? "kvalita ≤ " + Numbers.fmt(weather.maxQuality()) + " na " + weather.lookAheadHours() + " h"
                        : "vypnutá"),
                new Fact("Okno Priority dodávky", "do dalšího bodu, nejpozději " + properties.feedInWindowEnd()));
    }

    @Override
    public List<Table> tables() {
        BatteryProperties.Schedule summer = properties.summer();
        BatteryProperties.Schedule winter = properties.winter();

        java.util.TreeSet<Integer> selfUseHours = new java.util.TreeSet<>(summer.selfUseThresholds().keySet());
        selfUseHours.addAll(winter.selfUseThresholds().keySet());
        List<List<String>> selfUse = selfUseHours.stream().map(hour -> List.of(
                at(properties.cron(), hour),
                target(summer.selfUseThresholds().get(hour), false),
                target(summer.selfUseThresholds().get(hour), true),
                target(winter.selfUseThresholds().get(hour), false),
                target(winter.selfUseThresholds().get(hour), true))).toList();

        java.util.TreeSet<Integer> feedInHours = new java.util.TreeSet<>(summer.feedInThresholds().keySet());
        feedInHours.addAll(winter.feedInThresholds().keySet());
        List<List<String>> feedIn = feedInHours.stream().map(hour -> List.of(
                at(properties.cron(), hour),
                feedIn(summer.feedInThresholds().get(hour)),
                feedIn(winter.feedInThresholds().get(hour)))).toList();

        return List.of(
                new Table("Pozadu za plánem → Vlastní spotřeba",
                        List.of("Čas", "Léto", "Léto, víkend", "Zima", "Zima, víkend"), selfUse,
                        "Jedná jen v režimu Priorita dodávky: pod cílem minus tolerance ukončí okno a vrátí Vlastní spotřebu."),
                new Table("Napřed před plánem → Priorita dodávky",
                        List.of("Čas", "Léto", "Zima"), feedIn,
                        "Jedná jen ve Vlastní spotřebě a jen za slunečného výhledu; Priorita dodávky běží jako okno dálkového řízení."));
    }

    private String target(Integer base, boolean dayOff) {
        return base == null ? "–" : BatteryPolicy.selfUseTarget(properties, base, dayOff) + " %";
    }

    private String feedIn(Integer base) {
        return base == null ? "–" : "od " + BatteryPolicy.feedInTarget(properties, base) + " %";
    }


}
