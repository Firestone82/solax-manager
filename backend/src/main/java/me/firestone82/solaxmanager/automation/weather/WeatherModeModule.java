package me.firestone82.solaxmanager.automation.weather;

import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import me.firestone82.solaxmanager.automation.core.AbstractModule;
import me.firestone82.solaxmanager.automation.core.ModuleStateService;
import me.firestone82.solaxmanager.automation.core.PlannedAction;
import me.firestone82.solaxmanager.common.Numbers;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.inverter.control.ControlResult;
import me.firestone82.solaxmanager.inverter.control.InverterService;
import me.firestone82.solaxmanager.inverter.control.ModeService;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import me.firestone82.solaxmanager.season.Season;
import me.firestone82.solaxmanager.season.SeasonService;
import me.firestone82.solaxmanager.weather.WeatherHour;
import me.firestone82.solaxmanager.weather.WeatherService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Work mode by the weather: at the season's checkpoints it looks at the coming production
 * window (sunny → FEED_IN_PRIORITY, dull → SELF_USE); in every other hour it watches for a
 * thunderstorm and holds the battery in BACKUP while one passes.
 */
@Component
public class WeatherModeModule extends AbstractModule {

    public static final String ID = Origin.WEATHER;

    private final WeatherModeProperties properties;
    private final InverterService inverter;
    private final ModeService modes;
    private final WeatherService weather;
    private final SeasonService seasons;

    public WeatherModeModule(WeatherModeProperties properties, InverterService inverter, ModeService modes,
                             WeatherService weather, SeasonService seasons,
                             ModuleStateService moduleState, ActionLog actions, Clock clock) {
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
        return "Režim podle počasí";
    }

    @Override
    public String description() {
        return "V kontrolních hodinách nastaví režim podle výhledu výroby, ostatní hodiny hlídá bouřku (Záloha).";
    }

    @Override
    protected boolean configuredEnabled() {
        return properties.enabled();
    }

    @Scheduled(cron = "${automation.weather.cron}", zone = "${app.zone}")
    public void scheduledCheck() {
        run("Kontrola počasí", this::check);
    }

    public void check() {
        ZonedDateTime now = now();
        LocalDate day = now.toLocalDate();
        Season season = seasons.seasonOf(day);

        ModeService.Effective effective = modes.effective();
        if (effective.energy() != null) {
            actions.unchanged(ID, "Kontrola přeskočena", "běží prodej nebo nabíjení ze sítě");
            return;
        }

        Optional<WorkMode> mode = Optional.ofNullable(effective.mode());
        if (mode.isEmpty()) {
            actions.failed(ID, ActionType.CHECK, "Kontrola počasí selhala", "střídač nevrátil režim");
            return;
        }

        Optional<WeatherModeProperties.Check> check = properties.checks(season).stream()
                .filter(c -> c.at() == now.getHour())
                .findFirst();

        WeatherModePolicy.Decision decision;
        Instant until;

        if (check.isPresent()) {
            WeatherModeProperties.Check c = check.get();
            Instant from = day.atTime(c.from(), 0).atZone(clock.getZone()).toInstant();
            Instant to = day.atTime(c.to(), 0).atZone(clock.getZone()).toInstant().plus(Duration.ofHours(1));
            Optional<Integer> soc = inverter.currentBatterySoc();

            if (soc.isEmpty()) {
                actions.failed(ID, ActionType.CHECK, "Kontrola počasí selhala", "střídač nevrátil nabití");
                return;
            }

            decision = WeatherModePolicy.forecastCheck(properties, c, weather.averageQuality(from, to), soc.get(), mode.get());
            until = to;
        } else {
            Instant hour = now.toInstant().truncatedTo(ChronoUnit.HOURS);
            Optional<Double> storm = weather.averageQuality(hour, hour.plus(Duration.ofHours(properties.stormLookAheadHours())));
            Optional<Double> nextHour = weather.at(hour.plus(Duration.ofHours(1))).map(WeatherHour::quality);
            boolean ours = effective.window() != null
                    && effective.window().mode() == WorkMode.BACKUP
                    && ID.equals(effective.window().origin());

            decision = WeatherModePolicy.stormCheck(properties, storm, nextHour, mode.get(), ours);
            boolean stormNow = storm.map(q -> q > properties.stormThreshold()).orElse(false);
            // While the storm lasts the window covers the look-ahead; once it is only not calm
            // enough yet, one more hour at a time.
            until = hour.plus(Duration.ofHours(stormNow ? properties.stormLookAheadHours() : 2));
        }

        if (decision.target() == null) {
            actions.unchanged(ID, decision.title(), decision.detail());
            return;
        }

        ControlResult result = decision.target() == effective.base() && effective.window() != null
                ? modes.endWindow(ID, decision.title())
                : modes.apply(decision.target(), until, ID, false);

        if (result.outcome() == ControlResult.Outcome.UNCHANGED) {
            actions.unchanged(ID, decision.title(), decision.detail() + " - " + result.message());
            return;
        }

        actions.record(ID, ActionType.MODE_CHANGE, decision.title(), decision.detail() + " - " + result.message(),
                result.ok(), result.changed());
    }

    @Override
    public List<PlannedAction> plannedActions(LocalDate day) {
        Season season = seasons.seasonOf(day);
        CronExpression cron = CronExpression.parse(properties.cron());
        List<PlannedAction> planned = new ArrayList<>();

        for (WeatherModeProperties.Check c : properties.checks(season)) {
            ZonedDateTime at = cron.next(day.atTime(c.at(), 0).atZone(clock.getZone()).minusSeconds(1));
            if (at != null && at.getHour() == c.at()) {
                planned.add(PlannedAction.at(ID, at.toInstant(), "Výhled výroby",
                        String.format("okno %02d–%02d h, slunečno ≤ %s a baterie ≥ %d %% → Priorita dodávky",
                                c.from(), c.to() + 1, Numbers.fmt(properties.cloudyThreshold()), c.minBattery())));
            }
        }

        return planned;
    }

    @Override
    public List<Fact> facts() {
        Season season = seasons.current();
        return List.of(
                new Fact("Platí teď", season == Season.SUMMER ? "letní plán" : "zimní plán"),
                new Fact("Slunečno", "kvalita ≤ " + Numbers.fmt(properties.cloudyThreshold())),
                new Fact("Bouřka", "> " + Numbers.fmt(properties.stormThreshold()) + " v příštích " + properties.stormLookAheadHours() + " h"),
                new Fact("Konec zálohy", "příští hodina < " + Numbers.fmt(properties.stormClearThreshold())),
                new Fact("Kontroly", "v kontrolní hodiny výhled, jinak bouřka"));
    }

    @Override
    public List<Table> tables() {
        return List.of(
                checksTable("Výhled výroby – léto", Season.SUMMER),
                checksTable("Výhled výroby – zima", Season.WINTER));
    }

    private Table checksTable(String title, Season season) {
        List<List<String>> rows = properties.checks(season).stream()
                .map(c -> List.of(
                        at(properties.cron(), c.at()),
                        String.format("%02d:00–%02d:00", c.from(), c.to() + 1),
                        "od " + c.minBattery() + " %"))
                .toList();
        return new Table(title, List.of("Čas", "Sledované okno", "Baterie pro Prioritu dodávky"), rows,
                season == Season.SUMMER ? null
                        : "Slunečno a dost nabito → Priorita dodávky do konce okna, jinak Vlastní spotřeba. Obojí jako okno dálkového řízení.");
    }
}
