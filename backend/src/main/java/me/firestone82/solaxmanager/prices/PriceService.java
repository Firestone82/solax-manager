package me.firestone82.solaxmanager.prices;

import me.firestone82.solaxmanager.common.IntegrationMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Spot prices, fetched every {@code prices.cache-ttl} and kept in the database - so the
 * dashboard can draw past days and the statistics can value past exports.
 * <p>
 * Intervals are stored as instants. A day normally has 96 of them, but 92 on the day the
 * clocks go forward and 100 when they go back; the API lists them in order, so when the count
 * matches the length of the day they are laid out one after another from midnight, and only
 * otherwise placed by their local wall clock time.
 */
@Service
public class PriceService {

    private static final Logger log = LoggerFactory.getLogger(PriceService.class);
    private static final Duration SLOT = Duration.ofMinutes(15);

    private final PriceSource source;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final PriceProperties properties;

    private volatile Instant lastFetch = Instant.EPOCH;

    @Autowired
    public PriceService(PriceSource source, PriceProperties properties, JdbcClient jdbc, Clock clock) {
        this.source = source;
        this.properties = properties;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${prices.cache-ttl}", initialDelayString = "PT1S")
    public void scheduledRefresh() {
        refresh();
    }

    public synchronized boolean refresh() {
        Optional<PriceSource.RawPrices> fetched = source.fetch();
        if (fetched.isEmpty()) {
            return false;
        }

        LocalDate today = LocalDate.now(clock);
        List<PriceSlot> slots = new ArrayList<>(toSlots(today, fetched.get().today(), clock.getZone()));
        slots.addAll(toSlots(today.plusDays(1), fetched.get().tomorrow(), clock.getZone()));

        for (PriceSlot slot : slots) {
            LocalDate day = slot.start().atZone(clock.getZone()).toLocalDate();
            jdbc.sql("""
                            INSERT INTO price_slot (start_ts, end_ts, day, price_czk, price_eur, level) VALUES (?, ?, ?, ?, ?, ?)
                            ON CONFLICT(start_ts) DO UPDATE SET end_ts = excluded.end_ts, price_czk = excluded.price_czk,
                                price_eur = excluded.price_eur, level = excluded.level""")
                    .params(slot.start().toEpochMilli(), slot.end().toEpochMilli(), day.toString(), slot.price(),
                            slot.priceEur(), slot.level())
                    .update();
        }

        lastFetch = clock.instant();
        log.debug("Prices | stored {} intervals ({} for tomorrow)", slots.size(), fetched.get().tomorrow().size());
        return true;
    }

    /** Lays the API's intervals out as instants; see the class comment for the DST rule. */
    static List<PriceSlot> toSlots(LocalDate day, List<PriceSource.RawSlot> raw, ZoneId zone) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }

        ZonedDateTime dayStart = day.atStartOfDay(zone);
        long expected = Duration.between(dayStart, day.plusDays(1).atStartOfDay(zone)).dividedBy(SLOT);

        Map<Instant, PriceSlot> slots = new LinkedHashMap<>();

        for (int i = 0; i < raw.size(); i++) {
            PriceSource.RawSlot r = raw.get(i);
            Instant start = raw.size() == expected
                    ? dayStart.toInstant().plus(SLOT.multipliedBy(i))
                    : ZonedDateTime.of(day, LocalTime.of(r.hour(), r.minute()), zone).toInstant();

            slots.putIfAbsent(start, new PriceSlot(start, start.plus(SLOT), r.czkPerMwh() / 1000.0,
                    r.eurPerMwh() == null ? null : r.eurPerMwh() / 1000.0, r.level()));
        }

        return slots.values().stream().sorted(Comparator.comparing(PriceSlot::start)).toList();
    }

    // ------------------------------------------------------------------ queries

    public List<PriceSlot> forDay(LocalDate day) {
        return jdbc.sql("SELECT * FROM price_slot WHERE day = ? ORDER BY start_ts")
                .param(day.toString())
                .query((rs, n) -> new PriceSlot(
                        Instant.ofEpochMilli(rs.getLong("start_ts")),
                        Instant.ofEpochMilli(rs.getLong("end_ts")),
                        rs.getDouble("price_czk"),
                        rs.getObject("price_eur") == null ? null : rs.getDouble("price_eur"),
                        rs.getString("level")))
                .list();
    }

    /** Intervals starting within {@code [from, to)}. */
    public List<PriceSlot> between(Instant from, Instant to) {
        return jdbc.sql("SELECT * FROM price_slot WHERE start_ts >= ? AND start_ts < ? ORDER BY start_ts")
                .params(from.toEpochMilli(), to.toEpochMilli())
                .query((rs, n) -> new PriceSlot(
                        Instant.ofEpochMilli(rs.getLong("start_ts")),
                        Instant.ofEpochMilli(rs.getLong("end_ts")),
                        rs.getDouble("price_czk"),
                        rs.getObject("price_eur") == null ? null : rs.getDouble("price_eur"),
                        rs.getString("level")))
                .list();
    }

    public Optional<PriceSlot> at(Instant moment) {
        return jdbc.sql("SELECT * FROM price_slot WHERE start_ts <= ? AND end_ts > ? ORDER BY start_ts DESC LIMIT 1")
                .params(moment.toEpochMilli(), moment.toEpochMilli())
                .query((rs, n) -> new PriceSlot(
                        Instant.ofEpochMilli(rs.getLong("start_ts")),
                        Instant.ofEpochMilli(rs.getLong("end_ts")),
                        rs.getDouble("price_czk"),
                        rs.getObject("price_eur") == null ? null : rs.getDouble("price_eur"),
                        rs.getString("level")))
                .optional();
    }

    public Optional<PriceSlot> current() {
        Optional<PriceSlot> slot = at(clock.instant());
        if (slot.isEmpty() && clock.instant().isAfter(lastFetch.plus(Duration.ofMinutes(1)))) {
            refresh();
            slot = at(clock.instant());
        }
        return slot;
    }

    public boolean hasDay(LocalDate day) {
        return !forDay(day).isEmpty();
    }

    public double secondSupplyPrice() {
        return properties.secondSupplyPrice();
    }

    public void purgeOlderThan(Instant cutoff) {
        jdbc.sql("DELETE FROM price_slot WHERE start_ts < ?").param(cutoff.toEpochMilli()).update();
    }
}
