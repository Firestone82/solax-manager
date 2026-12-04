package me.firestone82.solaxmanager.inverter.sim;

import me.firestone82.solaxmanager.inverter.cloud.CloudReading;
import me.firestone82.solaxmanager.inverter.cloud.DeviceStatus;
import me.firestone82.solaxmanager.inverter.cloud.SolaxCloud;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Cloud view of the {@link SimulatedInverter}. Commands are applied after a delay, like the
 * real cloud queue. {@link #setRejecting(boolean)} and {@link #setSwallowing(boolean)} make it
 * misbehave the two ways the real one does: refuse outright, or accept and never deliver.
 */
public class SimulatedSolaxCloud implements SolaxCloud {

    private static final Logger log = LoggerFactory.getLogger(SimulatedSolaxCloud.class);

    private final SimulatedInverter inverter;
    private final Clock clock;
    private final Duration delay;
    private final ScheduledExecutorService queue = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "sim-cloud");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean rejecting;
    private volatile boolean swallowing;
    private volatile boolean exportSupported = false;

    public SimulatedSolaxCloud(SimulatedInverter inverter, Clock clock, Duration delay) {
        this.inverter = inverter;
        this.clock = clock;
        this.delay = delay;
    }

    public void setRejecting(boolean rejecting) {
        this.rejecting = rejecting;
    }

    public void setSwallowing(boolean swallowing) {
        this.swallowing = swallowing;
    }

    /** Like the real cloud, the hybrid's export endpoint is refused unless enabled here. */
    public void setExportSupported(boolean exportSupported) {
        this.exportSupported = exportSupported;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public Optional<CloudReading> read() {
        inverter.tick();
        int status = inverter.deviceStatus();
        return Optional.of(new CloudReading(
                clock.instant(),
                SimulatedInverter.SERIAL,
                status,
                DeviceStatus.toWorkMode(status).orElse(null),
                DeviceStatus.isRemoteControl(status),
                inverter.inverterPower(),
                38.0,
                inverter.pv(),
                inverter.grid(),
                inverter.load(),
                inverter.dailyYield(),
                inverter.dailyExport(),
                inverter.dailyImport(),
                inverter.soc(),
                97.0,
                inverter.battery(),
                21.0,
                inverter.dailyCharged(),
                inverter.dailyDischarged()
        ));
    }

    @Override
    public boolean setWorkMode(WorkMode mode) {
        return enqueue("work mode " + mode, () -> inverter.setWorkMode(mode));
    }

    @Override
    public boolean setExportLimit(int watts) {
        if (!exportSupported) {
            log.info("Simulated cloud | export control not supported on this inverter");
            return false;
        }
        return enqueue("export limit " + watts, () -> inverter.setExportLimit(watts));
    }

    @Override
    public boolean pushPower(int batteryWatts, Duration duration) {
        return enqueue("push power " + batteryWatts, () -> inverter.pushPower(batteryWatts, duration));
    }

    @Override
    public boolean socTarget(int targetSoc, int acWatts) {
        return enqueue("SOC target " + targetSoc, () -> inverter.socTarget(targetSoc, acWatts));
    }

    @Override
    public boolean exitRemoteControl() {
        return enqueue("exit remote control", inverter::exitRemoteControl);
    }

    @Override
    public boolean vppMode(VppMode mode, Duration duration) {
        SimulatedInverter.RemoteKind kind = switch (mode) {
            case SELF_CONSUME -> SimulatedInverter.RemoteKind.SELF_CONSUME;
            case SELF_CONSUME_CHARGE_ONLY -> SimulatedInverter.RemoteKind.CHARGE_ONLY;
            case PUSH_POWER_ZERO -> SimulatedInverter.RemoteKind.PUSH_ZERO;
        };
        return enqueue(mode + " for " + duration.toMinutes() + " min", () -> inverter.vppMode(kind, duration));
    }

    private boolean enqueue(String description, Runnable command) {
        if (rejecting) {
            log.info("Simulated cloud | rejected {}", description);
            return false;
        }

        if (swallowing) {
            log.info("Simulated cloud | accepted {} but will never deliver it", description);
            return true;
        }

        log.info("Simulated cloud | accepted {}, delivering in {}", description, delay);
        queue.schedule(command, delay.toMillis(), TimeUnit.MILLISECONDS);
        return true;
    }
}
