package me.firestone82.solaxmanager.gpio;

import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import me.firestone82.solaxmanager.common.Origin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Current position of the supply switch and its history. Every flip is stored and announced
 * with a {@link SupplyChangedEvent}, so the export limit is re-evaluated straight away.
 */
@Service
public class SupplyService {

    private static final Logger log = LoggerFactory.getLogger(SupplyService.class);

    public record SupplyChange(Instant ts, SupplyState state, boolean simulated) {
    }

    private final ConnectionSwitch connectionSwitch;
    private final JdbcClient jdbc;
    private final ActionLog actions;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public SupplyService(ConnectionSwitch connectionSwitch, JdbcClient jdbc, ActionLog actions,
                         ApplicationEventPublisher events, Clock clock) {
        this.connectionSwitch = connectionSwitch;
        this.jdbc = jdbc;
        this.actions = actions;
        this.events = events;
        this.clock = clock;

        SupplyState initial = connectionSwitch.state();
        log.info("Supply switch: {}{}", initial.label(), connectionSwitch.isFixed() ? " (no GPIO - default)" : "");

        // The state at start-up is recorded only if it differs from the last one on record,
        // otherwise every restart would draw a fake edge into the day's supply band.
        if (last().map(SupplyChange::state).orElse(null) != initial) {
            store(initial);
        }

        connectionSwitch.addListener(this::onChange);
    }

    public SupplyState current() {
        return connectionSwitch.state();
    }

    public boolean isMetered() {
        return current().isMetered();
    }

    /** No GPIO input: the supply is the configured default. */
    public boolean isFixed() {
        return connectionSwitch.isFixed();
    }

    private synchronized void onChange(SupplyState state) {
        // The input can report an edge without a change (contact bounce, a pulse shorter than
        // the debounce): the supply did not move, so there is nothing to record or re-evaluate.
        if (last().map(SupplyChange::state).orElse(null) == state) {
            log.debug("Supply switch reported {} again - no change", state);
            return;
        }
        store(state);
        actions.changed(Origin.SUPPLY, ActionType.SUPPLY_CHANGE, "Přepínač přípojky: " + state.label(),
                "GPIO " + state + (connectionSwitch.isFixed() ? " (bez GPIO)" : ""));
        events.publishEvent(new SupplyChangedEvent(state));
    }

    private void store(SupplyState state) {
        jdbc.sql("INSERT INTO supply_change (ts, state, simulated) VALUES (?, ?, ?)")
                .params(clock.millis(), state.name(), connectionSwitch.isFixed() ? 1 : 0)
                .update();
    }

    public List<SupplyChange> between(Instant from, Instant to) {
        return jdbc.sql("SELECT ts, state, simulated FROM supply_change WHERE ts >= ? AND ts < ? ORDER BY ts, id")
                .params(from.toEpochMilli(), to.toEpochMilli())
                .query((rs, n) -> new SupplyChange(Instant.ofEpochMilli(rs.getLong("ts")),
                        SupplyState.valueOf(rs.getString("state")), rs.getInt("simulated") == 1))
                .list();
    }

    public Optional<SupplyChange> lastBefore(Instant ts) {
        return jdbc.sql("SELECT ts, state, simulated FROM supply_change WHERE ts < ? ORDER BY ts DESC, id DESC LIMIT 1")
                .param(ts.toEpochMilli())
                .query((rs, n) -> new SupplyChange(Instant.ofEpochMilli(rs.getLong("ts")),
                        SupplyState.valueOf(rs.getString("state")), rs.getInt("simulated") == 1))
                .optional();
    }

    private Optional<SupplyChange> last() {
        return lastBefore(Instant.ofEpochMilli(Long.MAX_VALUE));
    }

    /** State at a moment in the past, from the history. */
    public SupplyState stateAt(Instant ts) {
        return lastBefore(ts.plusMillis(1)).map(SupplyChange::state).orElse(current());
    }
}
