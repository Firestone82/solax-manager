package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.operation.Progress;
import me.firestone82.solaxmanager.inverter.cloud.CloudReading;
import me.firestone82.solaxmanager.inverter.cloud.SolaxCloud;
import me.firestone82.solaxmanager.inverter.modbus.SolaxModbus;
import me.firestone82.solaxmanager.inverter.model.InverterSnapshot;
import me.firestone82.solaxmanager.inverter.model.Transport;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The one place that reads the inverter and changes its persistent settings.
 * <p>
 * <b>Reading</b> merges both transports: the cloud first, then Modbus on top, so the
 * authoritative values (battery, work mode, export limit) always come from Modbus when it
 * answers. The result is cached for {@code snapshot-cache}. A full reading takes several
 * seconds (one Modbus request a second), so the dashboard gets the last reading at once from
 * {@link #latest()} while a fresh one is read in the background.
 * <p>
 * <b>Writing</b> walks the configured transport chain (cloud first by default). A command the
 * cloud accepted is verified by reading the value back over Modbus - reads cost no flash
 * cycles - and only if it has not arrived within {@code verify-timeout} is it written over
 * Modbus. Nothing is written when the inverter already has the requested value.
 */
@Service
public class InverterService {

    private static final Logger log = LoggerFactory.getLogger(InverterService.class);

    /** The export limit register is in units of 10 W. */
    private static final int EXPORT_LIMIT_RESOLUTION = 10;

    private final SolaxModbus modbus;
    private final SolaxCloud cloud;
    private final ControlProperties properties;
    private final ModeChangeRepository modeChanges;
    private final Clock clock;

    private final ReentrantLock controlLock = new ReentrantLock(true);
    private final Object snapshotLock = new Object();
    private final Map<WorkMode, Instant> ownWrites = new ConcurrentHashMap<>();

    private volatile InverterSnapshot cached;
    private volatile Instant cachedAt = Instant.EPOCH;
    private final AtomicBoolean refreshing = new AtomicBoolean();

    public InverterService(SolaxModbus modbus, SolaxCloud cloud, ControlProperties properties,
                           ModeChangeRepository modeChanges, Clock clock) {
        this.modbus = modbus;
        this.cloud = cloud;
        this.properties = properties;
        this.modeChanges = modeChanges;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ reading

    public InverterSnapshot snapshot() {
        synchronized (snapshotLock) {
            if (cached != null && clock.instant().isBefore(cachedAt.plus(properties.snapshotCache()))) {
                return cached;
            }
            return refreshLocked();
        }
    }

    /**
     * The last reading without waiting: when it is older than {@code snapshot-cache} a new one
     * is read in the background and the next call gets it. Only the very first call, before
     * anything was read, waits for the inverter.
     */
    public InverterSnapshot latest() {
        return latest(properties.snapshotCache());
    }

    /**
     * The same, with a reading older than {@code maxAge} refreshed in the background - shorter
     * than {@code snapshot-cache} while someone watches a change take effect.
     */
    public InverterSnapshot latest(Duration maxAge) {
        InverterSnapshot last = cached;
        if (last == null) {
            return snapshot();
        }

        if (!clock.instant().isBefore(cachedAt.plus(maxAge)) && refreshing.compareAndSet(false, true)) {
            Thread.ofVirtual().name("snapshot-refresh").start(() -> {
                try {
                    refresh();
                } catch (RuntimeException e) {
                    log.warn("Inverter | background reading failed: {}", e.getMessage());
                } finally {
                    refreshing.set(false);
                }
            });
        }

        return last;
    }

    public InverterSnapshot refresh() {
        synchronized (snapshotLock) {
            return refreshLocked();
        }
    }

    public void invalidate() {
        cachedAt = Instant.EPOCH;
    }

    private InverterSnapshot refreshLocked() {
        InverterSnapshot.Builder builder = InverterSnapshot.builder(clock.instant());

        Optional<CloudReading> fromCloud = cloud.isEnabled() ? cloud.read() : Optional.empty();
        fromCloud.ifPresent(c -> builder
                .inverterSn(c.inverterSn())
                .deviceStatus(c.deviceStatus())
                .workMode(c.workMode())
                .remoteControl(c.remoteControl())
                .inverterPower(c.inverterPower())
                .inverterTemperature(c.inverterTemperature())
                .pvPower(c.pvPower())
                .gridPower(c.gridPower())
                .loadPower(c.loadPower())
                .dailyYield(c.dailyYield())
                .dailyExport(c.dailyExport())
                .dailyImport(c.dailyImport())
                .batterySoc(c.batterySoc())
                .batterySoh(c.batterySoh())
                .batteryPower(c.batteryPower())
                .batteryTemperature(c.batteryTemperature())
                .dailyCharged(c.dailyCharged())
                .dailyDischarged(c.dailyDischarged()));

        boolean fromModbus = modbus.isEnabled() && modbus.readInto(builder);

        InverterSnapshot snapshot = builder.modbus(fromModbus).cloud(fromCloud.isPresent()).build();

        if (!snapshot.isEmpty() || cached == null) {
            cached = snapshot;
            cachedAt = clock.instant();
        }

        return cached;
    }

    public boolean isModbusAvailable() {
        return modbus.isAvailable();
    }

    public boolean isCloudEnabled() {
        return cloud.isEnabled();
    }

    /** Current work mode, read fresh over Modbus when possible. */
    public Optional<WorkMode> currentWorkMode() {
        if (modbus.isAvailable()) {
            Optional<WorkMode> mode = modbus.readWorkMode();
            if (mode.isPresent()) {
                return mode;
            }
        }
        return Optional.ofNullable(snapshot().workMode());
    }

    public Optional<Integer> currentBatterySoc() {
        if (modbus.isAvailable()) {
            Optional<Integer> soc = modbus.readBatterySoc();
            if (soc.isPresent()) {
                return soc;
            }
        }
        return Optional.ofNullable(refresh().batterySoc());
    }

    public Optional<Integer> currentExportLimit() {
        if (modbus.isAvailable()) {
            Optional<Integer> limit = modbus.readExportLimit();
            if (limit.isPresent()) {
                return limit;
            }
        }
        return Optional.ofNullable(snapshot().exportLimit());
    }

    // ------------------------------------------------------------------ work mode

    public ControlResult setWorkMode(WorkMode target, String origin) {
        if (target == WorkMode.MANUAL) {
            return ControlResult.failed("MANUAL se nastavuje jen v rámci relace dálkového řízení");
        }

        controlLock.lock();
        try {
            Progress.step("Čtu aktuální režim ze střídače");
            WorkMode current = currentWorkMode().orElse(null);

            if (current == target) {
                return ControlResult.unchanged("střídač už je v režimu " + target.label());
            }

            ControlResult result = runChain(properties.workMode(), "work mode " + target,
                    () -> cloud.setWorkMode(target),
                    () -> modbus.writeWorkMode(target),
                    () -> modbus.readWorkMode(),
                    mode -> mode == target);

            if (result.changed()) {
                markOwnWrite(target);
                modeChanges.insert(clock.instant(), current, target, origin, result.transport());
            }

            invalidate();
            return result;
        } finally {
            controlLock.unlock();
        }
    }

    // ------------------------------------------------------------------ export limit

    public ControlResult setExportLimit(int watts, String origin) {
        controlLock.lock();
        try {
            Optional<Integer> current = currentExportLimit();

            if (current.isPresent() && Math.abs(current.get() - watts) < EXPORT_LIMIT_RESOLUTION) {
                return ControlResult.unchanged("limit dodávky už je " + current.get() + " W");
            }

            ControlResult result = runChain(properties.exportLimit(), "export limit " + watts + " W",
                    () -> cloud.setExportLimit(watts),
                    () -> modbus.writeExportLimit(watts),
                    () -> modbus.readExportLimit(),
                    limit -> Math.abs(limit - watts) < EXPORT_LIMIT_RESOLUTION);

            invalidate();
            return result;
        } finally {
            controlLock.unlock();
        }
    }

    // ------------------------------------------------------------------ chain

    /**
     * Tries each transport in order. A cloud command counts as done once Modbus reads the
     * expected value back; without Modbus to check against, the cloud's acceptance is taken
     * at its word.
     */
    <T> ControlResult runChain(Iterable<Transport> chain, String what,
                               Supplier<Boolean> viaCloud, Supplier<Boolean> viaModbus,
                               Supplier<Optional<T>> readBack, Predicate<T> arrived) {
        StringBuilder trail = new StringBuilder();

        for (Transport transport : chain) {
            switch (transport) {
                case CLOUD -> {
                    if (!cloud.isEnabled()) {
                        trail.append("cloud nedostupný; ");
                        continue;
                    }

                    Progress.step("Odesílám příkaz přes SolaX Cloud");
                    if (!viaCloud.get()) {
                        log.info("Control | cloud refused {}", what);
                        Progress.stepFailed("cloud odmítl");
                        trail.append("cloud odmítl; ");
                        continue;
                    }

                    if (!modbus.isAvailable()) {
                        return ControlResult.applied(Transport.CLOUD, false, trail + "odesláno přes cloud");
                    }

                    Progress.step("Čekám, až střídač příkaz převezme (ověřuji přes Modbus)");
                    if (awaitValue(readBack, arrived)) {
                        return ControlResult.applied(Transport.CLOUD, true, trail + "potvrzeno přes cloud");
                    }

                    Progress.stepFailed("nedoručeno do " + properties.verifyTimeout().toSeconds() + " s");

                    log.warn("Control | {} accepted by the cloud but not applied within {}", what, properties.verifyTimeout());
                    trail.append("cloud nedoručil do ").append(properties.verifyTimeout().toSeconds()).append(" s; ");
                }
                case MODBUS -> {
                    if (!modbus.isAvailable()) {
                        trail.append("Modbus nedostupný; ");
                        continue;
                    }

                    Progress.step("Zapisuji přímo do střídače přes Modbus");
                    if (viaModbus.get()) {
                        return ControlResult.applied(Transport.MODBUS, true, trail + "zapsáno přes Modbus");
                    }
                    Progress.stepFailed("zápis selhal");

                    trail.append("zápis přes Modbus selhal; ");
                }
            }
        }

        return ControlResult.failed(trail.isEmpty() ? "žádný transport není nastaven" : trail.toString().trim());
    }

    /** Polls a Modbus read until the predicate holds or {@code verify-timeout} passes. */
    public <T> boolean awaitValue(Supplier<Optional<T>> read, Predicate<T> arrived) {
        long deadline = System.currentTimeMillis() + properties.verifyTimeout().toMillis();

        while (System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(properties.verifyInterval().toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }

            Optional<T> value = read.get();
            if (value.isPresent() && arrived.test(value.get())) {
                return true;
            }
        }

        return false;
    }

    // ------------------------------------------------------------------ attribution

    public void markOwnWrite(WorkMode mode) {
        ownWrites.put(mode, clock.instant());
    }

    /** Whether this application set the given mode recently enough to claim it. */
    public boolean isOwnWrite(WorkMode mode) {
        Instant at = ownWrites.get(mode);
        return at != null && clock.instant().isBefore(at.plus(properties.attributionWindow()));
    }

    public Optional<ModeChange> lastModeChange() {
        return modeChanges.last();
    }
}
