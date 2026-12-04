package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

/**
 * Work mode as the automation thinks of it: "behave like X until T".
 * <p>
 * The persistent work mode is the inverter's base, and every change the automation makes is a
 * window on top of it - a remote control session that ends on its own (see
 * {@link RemoteControlService}). Asking for the base mode ends the running window; asking for
 * the mode a window already runs in extends it.
 */
@Service
public class ModeService {

    private final InverterService inverter;
    private final RemoteControlService remote;
    private final Clock clock;

    public ModeService(InverterService inverter, RemoteControlService remote, Clock clock) {
        this.inverter = inverter;
        this.remote = remote;
        this.clock = clock;
    }

    /**
     * What the inverter is doing right now.
     *
     * @param mode       the mode it behaves like (a window's mode, or the persistent one)
     * @param persistent the persistent work mode it returns to
     * @param window     the running mode window, if any
     * @param energy     a running selling/charging session, if any
     */
    public record Effective(WorkMode mode, WorkMode persistent, RemoteSession window, RemoteSession energy) {

        /** The mode the inverter goes back to when the window ends. */
        public WorkMode base() {
            return window != null && window.managed() && window.restoreMode() != null ? window.restoreMode() : persistent;
        }
    }

    public Effective effective() {
        Optional<RemoteSession> session = remote.active();
        WorkMode persistent = inverter.currentWorkMode().orElse(null);
        RemoteSession window = session.filter(RemoteSession::isModeWindow).orElse(null);
        RemoteSession energy = session.filter(s -> s.kind().isEnergy()).orElse(null);
        return new Effective(window != null ? window.mode() : persistent, persistent, window, energy);
    }

    /** The same, from the cached snapshot - for the dashboard, which polls. */
    public Effective effectiveCached() {
        Optional<RemoteSession> session = remote.active();
        WorkMode persistent = inverter.snapshot().workMode();
        RemoteSession window = session.filter(RemoteSession::isModeWindow).orElse(null);
        RemoteSession energy = session.filter(s -> s.kind().isEnergy()).orElse(null);
        return new Effective(window != null ? window.mode() : persistent, persistent, window, energy);
    }

    /**
     * Make the inverter behave like {@code target} until {@code until}.
     *
     * @param until  end of the window; {@code null} = the end of today
     * @param manual a person asked - may replace a selling or charging session
     */
    public ControlResult apply(WorkMode target, Instant until, String origin, boolean manual) {
        Effective now = effective();
        Instant end = until != null ? until : LocalDate.now(clock).plusDays(1).atStartOfDay(clock.getZone()).toInstant();

        if (now.energy() != null && !manual) {
            return ControlResult.unchanged("běží " + describe(now.energy()) + " - režim se teď nemění");
        }

        RemoteSession window = now.window();

        if (window != null) {
            if (window.mode() == target) {
                return remote.extend(window, end);
            }

            if (target == now.base()) {
                return remote.exit(origin, "návrat na trvalý režim " + target.label());
            }
        } else if (now.energy() == null && target == now.persistent()) {
            return ControlResult.unchanged("střídač už je v režimu " + target.label());
        }

        Duration duration = Duration.between(clock.instant(), end);
        if (duration.isNegative() || duration.isZero()) {
            return ControlResult.unchanged("okno by už skončilo");
        }

        return remote.start(RemoteControlService.Request.window(target, duration), origin).result();
    }

    /** Ends the running mode window, if any, so the inverter is back in its persistent mode. */
    public ControlResult endWindow(String origin, String reason) {
        Effective now = effective();
        if (now.window() == null) {
            return ControlResult.unchanged("žádné okno režimu neběží");
        }
        return remote.exit(origin, reason);
    }

    private static String describe(RemoteSession session) {
        return switch (session.kind()) {
            case DISCHARGE -> "prodej do sítě";
            case CHARGE, CHARGE_TO_SOC -> "nabíjení ze sítě";
            case MODE_WINDOW -> "okno režimu";
        };
    }
}
