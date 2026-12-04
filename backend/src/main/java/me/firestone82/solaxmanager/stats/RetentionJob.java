package me.firestone82.solaxmanager.stats;

import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.inverter.modbus.ModbusProperties;
import me.firestone82.solaxmanager.inverter.modbus.WriteBudget;
import me.firestone82.solaxmanager.prices.PriceService;
import me.firestone82.solaxmanager.weather.WeatherService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

/**
 * Keeps the database (and the Pi's SD card) from growing without end. Daily totals are kept
 * forever; raw samples, activity, weather and prices for the configured time.
 */
@Component
public class RetentionJob {

    private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

    private final StatsProperties properties;
    private final ModbusProperties modbusProperties;
    private final StatsService stats;
    private final ActionLog actions;
    private final WeatherService weather;
    private final PriceService prices;
    private final WriteBudget budget;
    private final Clock clock;

    public RetentionJob(StatsProperties properties, ModbusProperties modbusProperties, StatsService stats,
                        ActionLog actions, WeatherService weather, PriceService prices, WriteBudget budget, Clock clock) {
        this.properties = properties;
        this.modbusProperties = modbusProperties;
        this.stats = stats;
        this.actions = actions;
        this.weather = weather;
        this.prices = prices;
        this.budget = budget;
        this.clock = clock;
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "${app.zone}")
    public void purge() {
        Instant now = clock.instant();
        stats.purgeSamplesOlderThan(now.minus(properties.sampleRetention()));
        actions.purgeOlderThan(now.minus(properties.actionRetention()));
        weather.purgeOlderThan(now.minus(properties.weatherRetention()));
        prices.purgeOlderThan(now.minus(properties.priceRetention()));
        budget.purgeOlderThan(now.minus(modbusProperties.writeWindow().multipliedBy(2)));
        log.info("Retention | old samples, activity, weather and prices purged");
    }
}
