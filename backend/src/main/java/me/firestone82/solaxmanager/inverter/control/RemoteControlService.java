package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.operation.Progress;
import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import me.firestone82.solaxmanager.inverter.cloud.DeviceStatus;
import me.firestone82.solaxmanager.inverter.cloud.SolaxCloud;
import me.firestone82.solaxmanager.inverter.modbus.SolaxModbus;
import me.firestone82.solaxmanager.inverter.model.ManualMode;
import me.firestone82.solaxmanager.inverter.model.Transport;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remote control sessions: selling, charging, and work mode windows.
 * <p>
 * The preferred way is always a cloud remote control session. It carries its own duration (or
 * target SOC) and the inverter returns to its persistent work mode by itself - even if this
 * application dies mid-session - and nothing is written to the inverter's settings:
 * <ul>
 *   <li>selling and charging: push power (mode 4) or SOC target (mode 3);</li>
 *   <li>a work mode for a while: self-consume (mode 6), charge only (mode 7) or push power zero
 *       (mode 5), as configured in {@code solax.control.remote-modes}.</li>
 * </ul>
 * When the cloud refuses or is unavailable, the fallback is a persistent write - MANUAL force
 * charge/discharge for selling and charging, the work mode itself for a mode window. The
 * inverter will not undo that on its own, so such a session is <em>managed</em>: stored in the
 * database and ended by this service - on time, at the target SOC, at the reserve, or after a
 * restart.
 * <p>
 * Only one session runs at a time; starting one replaces the running one. Who may replace whom
 * (selling outranks a mode window, a person outranks the automation) is decided by the callers.
 */
@Service
public class RemoteControlService {

    private static final Logger log = LoggerFactory.getLogger(RemoteControlService.class);

    /** A cloud session counts as finished this long after its planned end. */
    private static final Duration CLOUD_END_GRACE = Duration.ofMinutes(2);
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final InverterService inverter;
    private final SolaxModbus modbus;
    private final SolaxCloud cloud;
    private final ControlProperties properties;
    private final RemoteSessionRepository sessions;
    private final ModeChangeRepository modeChanges;
    private final ActionLog actions;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final int reserveSoc;
    /** Cloud charging and selling sessions whose battery is watched, by session id. */
    private final Map<Long, Delivery> deliveries = new ConcurrentHashMap<>();

    private record Delivery(int attempts, Instant lastSent, boolean settled) {
    }

    public RemoteControlService(InverterService inverter, SolaxModbus modbus, SolaxCloud cloud,
                                ControlProperties properties, RemoteSessionRepository sessions,
                                ModeChangeRepository modeChanges, ActionLog actions,
                                ApplicationEventPublisher events, Clock clock,
                                @Value("${automation.selling.reserve}") int reserveSoc) {
        this.inverter = inverter;
        this.modbus = modbus;
        this.cloud = cloud;
        this.properties = properties;
        this.sessions = sessions;
        this.modeChanges = modeChanges;
        this.actions = actions;
        this.events = events;
        this.clock = clock;
        this.reserveSoc = reserveSoc;
    }

    public record Request(RemoteSession.Kind kind, int power, Duration duration, Integer targetSoc, WorkMode mode) {

        public static Request discharge(int watts, Duration duration) {
            return new Request(RemoteSession.Kind.DISCHARGE, watts, duration, null, null);
        }

        public static Request charge(int watts, Duration duration) {
            return new Request(RemoteSession.Kind.CHARGE, watts, duration, null, null);
        }

        public static Request chargeTo(int targetSoc, int watts) {
            return new Request(RemoteSession.Kind.CHARGE_TO_SOC, watts, null, targetSoc, null);
        }

        /** Behave like {@code mode} for {@code duration}. */
        public static Request window(WorkMode mode, Duration duration) {
            return new Request(RemoteSession.Kind.MODE_WINDOW, 0, duration, null, mode);
        }
    }

    public record StartResult(ControlResult result, RemoteSession session) {
    }

    public Optional<RemoteSession> active() {
        return sessions.findActive();
    }

    public int reserveSoc() {
        return reserveSoc;
    }

    // ------------------------------------------------------------------ start

    public synchronized StartResult start(Request request, String origin) {
        if (request.kind().isEnergy() && request.power() <= 0) {
            return new StartResult(ControlResult.failed("výkon musí být kladný"), null);
        }

        if (request.kind() == RemoteSession.Kind.MODE_WINDOW
                && (request.mode() == null || request.mode() == WorkMode.MANUAL
                || request.duration() == null || request.duration().isNegative() || request.duration().isZero())) {
            return new StartResult(ControlResult.failed("okno režimu potřebuje režim a kladnou dobu"), null);
        }

        Optional<RemoteSession> running = active();
        if (running.isPresent()) {
            log.info("Remote control | replacing running session #{} ({})", running.get().id(), running.get().kind());
            ControlResult ended = exit(origin, "nahrazeno novou relací");
            if (!ended.ok()) {
                return new StartResult(ControlResult.failed("běžící relaci se nepodařilo ukončit: " + ended.message()), null);
            }
        }

        return request.kind() == RemoteSession.Kind.MODE_WINDOW
                ? startWindow(request, origin)
                : startEnergy(request, origin);
    }

    private StartResult startEnergy(Request request, String origin) {
        Instant now = clock.instant();
        Instant endsAt = request.duration() == null ? null : now.plus(request.duration());
        StringBuilder trail = new StringBuilder();

        for (Transport transport : properties.remoteControl()) {
            if (transport == Transport.CLOUD) {
                if (!cloud.isEnabled()) {
                    trail.append("cloud nedostupný; ");
                    continue;
                }

                Progress.step("Odesílám příkaz dálkového řízení přes SolaX Cloud");
                boolean accepted = sendEnergy(request.kind(), request.power(), request.duration(), request.targetSoc());

                if (!accepted) {
                    Progress.stepFailed("cloud odmítl");
                    trail.append("cloud odmítl; ");
                    continue;
                }

                if (modbus.isAvailable()) {
                    Progress.step("Čekám, až střídač převezme dálkové řízení (ověřuji přes Modbus)");
                }
                boolean verified = !modbus.isAvailable()
                        || inverter.awaitValue(modbus::readRemoteControlActive, active -> active);

                if (verified) {
                    RemoteSession session = sessions.insert(request.kind(), Transport.CLOUD, origin, now, endsAt,
                            request.targetSoc(), request.power(), null, null, false);
                    deliveries.put(session.id(), new Delivery(1, now, false));
                    inverter.invalidate();
                    return new StartResult(ControlResult.applied(Transport.CLOUD, modbus.isAvailable(),
                            trail + "dálkové řízení přes cloud"), session);
                }

                log.warn("Remote control | cloud accepted the session but the inverter did not enter remote control within {}",
                        properties.verifyTimeout());
                Progress.stepFailed("nedoručeno do " + properties.verifyTimeout().toSeconds() + " s");
                Progress.step("Ruším nedoručený příkaz v cloudu");
                // Do not leave a late delivery running alongside the fallback.
                cloud.exitRemoteControl();
                trail.append("cloud nedoručil do ").append(properties.verifyTimeout().toSeconds()).append(" s; ");
            } else {
                if (!modbus.isAvailable()) {
                    trail.append("Modbus nedostupný; ");
                    continue;
                }

                WorkMode restore = inverter.currentWorkMode()
                        .filter(mode -> mode != WorkMode.MANUAL)
                        .orElse(WorkMode.SELF_USE);
                ManualMode manual = request.kind() == RemoteSession.Kind.DISCHARGE
                        ? ManualMode.FORCE_DISCHARGE
                        : ManualMode.FORCE_CHARGE;

                Progress.step("Zapisuji náhradní režim MANUAL přímo přes Modbus");
                // Sub-mode first, so the inverter never sits in MANUAL with a stale one.
                if (!modbus.writeManualMode(manual) || !modbus.writeWorkMode(WorkMode.MANUAL)) {
                    Progress.stepFailed("zápis selhal");
                    trail.append("zápis MANUAL přes Modbus selhal; ");
                    continue;
                }

                inverter.markOwnWrite(WorkMode.MANUAL);
                modeChanges.insert(now, restore, WorkMode.MANUAL, origin, Transport.MODBUS);
                RemoteSession session = sessions.insert(request.kind(), Transport.MODBUS, origin, now, endsAt,
                        request.targetSoc(), request.power(), restore, null, true);
                inverter.invalidate();

                return new StartResult(ControlResult.applied(Transport.MODBUS, true,
                        trail + "náhradní režim MANUAL přes Modbus, po skončení návrat na " + restore.label()), session);
            }
        }

        return new StartResult(ControlResult.failed(trail.isEmpty() ? "žádný transport" : trail.toString().trim()), null);
    }

    /**
     * A work mode for a while: the configured remote control mode over the cloud, or the
     * persistent work mode (restored at the end) when that is not possible.
     */
    private StartResult startWindow(Request request, String origin) {
        Instant now = clock.instant();
        Duration duration = clamp(request.duration());
        Instant endsAt = now.plus(duration);
        WorkMode mode = request.mode();
        ControlProperties.RemoteModeStrategy strategy = properties.strategyFor(mode);
        StringBuilder trail = new StringBuilder();

        Optional<SolaxCloud.VppMode> vpp = strategy.vppMode();
        if (vpp.isPresent() && properties.remoteControl().contains(Transport.CLOUD)) {
            if (!cloud.isEnabled()) {
                trail.append("cloud nedostupný; ");
            } else if (!sendWindow(vpp.get(), duration)) {
                Progress.stepFailed("cloud odmítl");
                trail.append("cloud odmítl; ");
            } else {
                if (properties.verifyModeWindows() && modbus.isAvailable()) {
                    Progress.step("Čekám, až střídač převezme dálkové řízení (ověřuji přes Modbus)");
                }
                boolean verified = !properties.verifyModeWindows() || !modbus.isAvailable()
                        || inverter.awaitValue(modbus::readRemoteControlActive, active -> active);

                if (verified) {
                    RemoteSession session = sessions.insert(RemoteSession.Kind.MODE_WINDOW, Transport.CLOUD, origin, now,
                            endsAt, null, 0, null, mode, false);
                    inverter.invalidate();
                    return new StartResult(ControlResult.applied(Transport.CLOUD, properties.verifyModeWindows(),
                            trail + mode.label() + " dálkovým řízením do " + time(endsAt)), session);
                }

                cloud.exitRemoteControl();
                trail.append("cloud nedoručil do ").append(properties.verifyTimeout().toSeconds()).append(" s; ");
            }
        } else if (vpp.isEmpty()) {
            trail.append("režim ").append(mode.label()).append(" se nastavuje trvale; ");
        }

        // Fallback: write the work mode and restore it when the window ends.
        WorkMode persistent = inverter.currentWorkMode().orElse(null);
        if (persistent == mode) {
            return new StartResult(ControlResult.unchanged(trail + "střídač už je trvale v režimu " + mode.label()), null);
        }

        ControlResult written = inverter.setWorkMode(mode, origin);
        if (!written.changed()) {
            return new StartResult(ControlResult.failed(trail + written.message()), null);
        }

        WorkMode restore = persistent == null || persistent == WorkMode.MANUAL ? WorkMode.SELF_USE : persistent;
        RemoteSession session = sessions.insert(RemoteSession.Kind.MODE_WINDOW, written.transport(), origin, now, endsAt,
                null, 0, restore, mode, true);

        return new StartResult(ControlResult.applied(written.transport(), written.verified(),
                trail + written.message() + ", v " + time(endsAt) + " návrat na " + restore.label()), session);
    }

    // ------------------------------------------------------------------ extend

    /**
     * Moves the end of a running mode window later. A cloud window is re-sent with the new
     * duration (the inverter takes the newest command); a managed one just gets a later end.
     */
    public synchronized ControlResult extend(RemoteSession session, Instant until) {
        if (!session.isModeWindow() || session.endsAt() == null || !until.isAfter(session.endsAt())) {
            return ControlResult.unchanged("okno už běží do " + time(session.endsAt()));
        }

        Instant now = clock.instant();
        Instant capped = until.isAfter(now.plus(properties.maxWindow())) ? now.plus(properties.maxWindow()) : until;

        if (session.managed()) {
            sessions.extend(session.id(), capped);
            return ControlResult.applied(session.transport(), true, "okno prodlouženo do " + time(capped));
        }

        Optional<SolaxCloud.VppMode> vpp = properties.strategyFor(session.mode()).vppMode();
        if (vpp.isEmpty() || !cloud.isEnabled() || !cloud.vppMode(vpp.get(), Duration.between(now, capped))) {
            return ControlResult.failed("cloud odmítl prodloužení, okno skončí v " + time(session.endsAt()));
        }

        sessions.extend(session.id(), capped);
        inverter.invalidate();
        return ControlResult.applied(Transport.CLOUD, false, "okno prodlouženo do " + time(capped));
    }

    // ------------------------------------------------------------------ exit

    public synchronized ControlResult exit(String origin, String reason) {
        Optional<RemoteSession> current = active();

        if (current.isEmpty()) {
            Boolean remote = inverter.refresh().remoteControl();
            if (!Boolean.TRUE.equals(remote)) {
                return ControlResult.unchanged("žádné dálkové řízení neběží");
            }

            // Started elsewhere (SolaX app) - the cloud is the only way out.
            Progress.step("Ukončuji dálkové řízení přes SolaX Cloud");
            boolean ok = cloud.isEnabled() && cloud.exitRemoteControl();
            inverter.invalidate();
            return ok
                    ? ControlResult.applied(Transport.CLOUD, false, "ukončeno přes cloud (relace nezahájená touto aplikací)")
                    : ControlResult.failed("relaci nezahájenou touto aplikací lze ukončit jen přes cloud, ten ji odmítl");
        }

        RemoteSession session = current.get();
        ControlResult result;

        if (session.managed()) {
            WorkMode restore = session.restoreMode() == null ? WorkMode.SELF_USE : session.restoreMode();
            Progress.step("Vracím trvalý režim " + restore.label());
            result = inverter.setWorkMode(restore, origin);

            if (!result.ok()) {
                actions.failed(origin, ActionType.REMOTE_CONTROL, "Nepodařilo se vrátit trvalý režim",
                        "návrat na " + restore.label() + ": " + result.message() + " - zkusí se znovu při další kontrole");
                return result;
            }
        } else {
            Progress.step("Ukončuji dálkové řízení přes SolaX Cloud");
            boolean ok = cloud.isEnabled() && cloud.exitRemoteControl();

            if (!ok) {
                Progress.stepFailed("cloud odmítl");
                return ControlResult.failed("cloud odmítl ukončení dálkového řízení");
            }

            if (!session.isModeWindow() && modbus.isAvailable()) {
                Progress.step("Ověřuji přes Modbus, že střídač dálkové řízení opustil");
            }
            boolean verified = session.isModeWindow() || !modbus.isAvailable()
                    || inverter.awaitValue(modbus::readRemoteControlActive, active -> !active);
            result = ControlResult.applied(Transport.CLOUD, verified && modbus.isAvailable() && !session.isModeWindow(),
                    "dálkové řízení ukončeno přes cloud");
        }

        finish(session, reason);
        return result;
    }

    private void finish(RemoteSession session, String reason) {
        deliveries.remove(session.id());
        sessions.end(session.id(), clock.instant(), reason);
        inverter.invalidate();
        RemoteSession ended = sessions.findById(session.id()).orElse(session);
        events.publishEvent(new RemoteSessionEndedEvent(ended, reason));
    }

    // ------------------------------------------------------------------ guard

    /**
     * Ends what has to be ended: managed sessions on time or at their target, every discharge
     * at the reserve; and notices cloud sessions the inverter has finished by itself.
     */
    @Scheduled(fixedDelayString = "${solax.control.session-guard-interval}", initialDelayString = "PT20S")
    public void guard() {
        Optional<RemoteSession> current = active();
        if (current.isEmpty()) {
            return;
        }

        RemoteSession session = current.get();
        Instant now = clock.instant();
        Integer soc = session.isModeWindow() ? null : inverter.currentBatterySoc().orElse(null);

        if (session.isDischarge() && soc != null && soc <= reserveSoc) {
            ControlResult result = exit(session.origin(), "dosažena rezerva " + reserveSoc + " %");
            actions.record(session.origin(), ActionType.SELL_END, "Vybíjení ukončeno na rezervě",
                    "baterie " + soc + " %, rezerva " + reserveSoc + " % - " + result.message(), result.ok(), true);
            return;
        }

        if (session.kind() == RemoteSession.Kind.CHARGE_TO_SOC && soc != null && session.targetSoc() != null
                && soc >= session.targetSoc()) {
            if (session.managed()) {
                ControlResult result = exit(session.origin(), "dosaženo " + session.targetSoc() + " %");
                actions.record(session.origin(), ActionType.CHARGE, "Nabíjení dokončeno",
                        "baterie " + soc + " % - " + result.message(), result.ok(), true);
            } else {
                finish(session, "dosaženo " + session.targetSoc() + " %");
                actions.changed(session.origin(), ActionType.CHARGE, "Nabíjení dokončeno", "baterie " + soc + " %");
            }
            return;
        }

        if (session.managed()) {
            if (session.endsAt() != null && !now.isBefore(session.endsAt())) {
                ControlResult result = exit(session.origin(), "uplynul plánovaný čas");
                ActionType type = session.isModeWindow() ? ActionType.MODE_CHANGE
                        : session.isDischarge() ? ActionType.SELL_END : ActionType.CHARGE;
                actions.record(session.origin(), type, session.isModeWindow()
                                ? "Konec okna " + session.mode().label() + ", návrat na trvalý režim"
                                : "Náhradní režim MANUAL ukončen",
                        result.message(), result.ok(), true);
            }
            return;
        }

        // Cloud: the inverter ends the session itself.
        if (session.endsAt() != null && now.isAfter(session.endsAt().plus(CLOUD_END_GRACE))) {
            finish(session, "uplynul plánovaný čas");
            return;
        }

        if (!session.isModeWindow()) {
            checkDelivery(session, soc, now);
        }

        // The register reliably reflects modes 1-4 only, so mode windows end by time alone.
        if (!session.isModeWindow() && modbus.isAvailable()
                && now.isAfter(session.startedAt().plus(properties.verifyTimeout()))) {
            Optional<Boolean> remote = modbus.readRemoteControlActive();
            if (remote.isPresent() && !remote.get()) {
                finish(session, "střídač opustil dálkové řízení");
            }
        }
    }

    /**
     * After a restart: a managed session whose time is up is ended now, one still running is
     * left to the guard.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        active().ifPresent(session -> {
            log.info("Remote control | session #{} ({} via {}) was running before the restart",
                    session.id(), session.kind(), session.transport());

            Instant now = clock.instant();
            boolean expired = session.endsAt() != null && !now.isBefore(session.endsAt());

            if (expired) {
                if (session.managed()) {
                    ControlResult result = exit(session.origin(), "ukončeno po restartu aplikace");
                    actions.record(session.origin(), ActionType.REMOTE_CONTROL, "Trvalý režim vrácen po restartu",
                            result.message(), result.ok(), true);
                } else {
                    finish(session, "skončila během restartu aplikace");
                }
            }
        });
    }

    // ------------------------------------------------------------------ delivery

    private boolean sendWindow(SolaxCloud.VppMode mode, Duration duration) {
        Progress.step("Odesílám příkaz dálkového řízení přes SolaX Cloud");
        return cloud.vppMode(mode, duration);
    }

    private boolean sendEnergy(RemoteSession.Kind kind, int power, Duration duration, Integer targetSoc) {
        return switch (kind) {
            case DISCHARGE -> cloud.pushPower(power, duration);
            case CHARGE -> cloud.pushPower(-power, duration);
            case CHARGE_TO_SOC -> cloud.socTarget(targetSoc, power);
            case MODE_WINDOW -> false;
        };
    }

    /**
     * Watches the battery of a cloud charging or selling session: once it moves, the session
     * is confirmed on the dashboard; if it does not within the delivery timeout, the command is
     * sent again, and if it still does not, the dashboard says the inverter does not react.
     */
    private void checkDelivery(RemoteSession session, Integer soc, Instant now) {
        Delivery delivery = deliveries.computeIfAbsent(session.id(), id -> new Delivery(1, now, false));
        if (delivery.settled() || !modbus.isAvailable()) {
            return;
        }

        Integer watts = modbus.readBatteryPower().orElse(null);
        DeliveryCheck.Verdict verdict = DeliveryCheck.judge(session, watts, soc, reserveSoc,
                delivery.attempts(), delivery.lastSent(), now, properties.deliveryTimeout());
        ActionType type = session.isDischarge() ? ActionType.SELL_START : ActionType.CHARGE;
        String what = session.isDischarge() ? "vybíjí" : "nabíjí";

        switch (verdict) {
            case WAIT -> {
            }
            case NOT_APPLICABLE -> deliveries.put(session.id(), new Delivery(delivery.attempts(), delivery.lastSent(), true));
            case DELIVERED -> {
                deliveries.put(session.id(), new Delivery(delivery.attempts(), delivery.lastSent(), true));
                actions.changed(session.origin(), type, "Baterie se " + what,
                        Math.abs(watts) + " W" + (delivery.attempts() > 1 ? " - až po opakovaném odeslání příkazu" : ""));
            }
            case RESEND -> {
                Duration remaining = session.endsAt() == null ? null : Duration.between(now, session.endsAt());
                if (remaining != null && remaining.compareTo(Duration.ofMinutes(1)) < 0) {
                    deliveries.put(session.id(), new Delivery(delivery.attempts(), delivery.lastSent(), true));
                    return;
                }

                log.warn("Remote control | session #{}: battery at {} W after {}, sending the command again",
                        session.id(), watts, Duration.between(delivery.lastSent(), now));
                boolean sent = sendEnergy(session.kind(), session.power(), remaining, session.targetSoc());
                deliveries.put(session.id(), new Delivery(delivery.attempts() + 1, now, false));
                inverter.invalidate();
                actions.record(session.origin(), type, "Baterie na příkaz nereaguje, posílám ho znovu",
                        situation(watts, delivery, now) + (sent ? "" : "; cloud nový příkaz odmítl"), sent, false);
            }
            case GIVE_UP -> {
                log.warn("Remote control | session #{}: the battery does not follow ({} W) even after the command was sent again",
                        session.id(), watts);
                deliveries.put(session.id(), new Delivery(delivery.attempts(), delivery.lastSent(), true));
                actions.failed(session.origin(), type, "Střídač baterii ne" + what,
                        situation(watts, delivery, now) + " - relace dál běží, ukončit ji jde z nástěnky");
            }
        }
    }

    private String situation(Integer watts, Delivery delivery, Instant now) {
        Integer status = inverter.snapshot().deviceStatus();
        String detail = "baterie " + watts + " W " + Duration.between(delivery.lastSent(), now).toMinutes()
                + " min po odeslání příkazu, stav střídače: " + DeviceStatus.describe(status);
        if (status != null && (status == 100 || status == 109 || status == 110)) {
            detail += " (nečinný střídač s baterií na minimu ji nemusí probudit)";
        }
        return detail;
    }

    // ------------------------------------------------------------------ helpers

    private Duration clamp(Duration duration) {
        return duration.compareTo(properties.maxWindow()) > 0 ? properties.maxWindow() : duration;
    }

    private String time(Instant instant) {
        if (instant == null) {
            return "–";
        }
        ZoneId zone = clock.getZone();
        return HH_MM.format(instant.atZone(zone));
    }
}
