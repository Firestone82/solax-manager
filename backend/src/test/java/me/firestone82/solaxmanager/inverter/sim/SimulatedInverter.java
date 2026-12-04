package me.firestone82.solaxmanager.inverter.sim;

import me.firestone82.solaxmanager.inverter.cloud.DeviceStatus;
import me.firestone82.solaxmanager.inverter.model.ManualMode;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;

/**
 * A small physical model of the installation: PV following the sun, a house load, a battery,
 * the work modes and remote control sessions. Both the simulated Modbus registers and the
 * simulated cloud are views onto this one object, so a command sent over one transport shows
 * up when reading the other - exactly what the cloud-then-verify-over-Modbus logic needs.
 */
public class SimulatedInverter {

    private static final Logger log = LoggerFactory.getLogger(SimulatedInverter.class);

    public static final String SERIAL = "SIMX3G4000001";

    private static final double MAX_BATTERY_POWER = 6000;
    private static final double MIN_SOC = 10;

    public enum RemoteKind {PUSH_POWER, SOC_TARGET, PUSH_ZERO, SELF_CONSUME, CHARGE_ONLY}

    private final Clock clock;
    private final SimulationProperties properties;

    private double soc;
    private WorkMode workMode;
    private ManualMode manualMode = ManualMode.STOP_CHARGE_DISCHARGE;
    private int exportLimit = 3950;
    private boolean unlocked = false;

    private RemoteKind remoteKind;
    /** Positive charges, negative discharges. */
    private double remoteBatteryPower;
    private Instant remoteUntil;
    private int remoteTargetSoc;

    private Instant lastTick;
    private LocalDate day;

    private double pv, load, battery, grid;
    private double dailyYield, dailyExport, dailyImport, dailyCharged, dailyDischarged;

    public SimulatedInverter(Clock clock, SimulationProperties properties) {
        this.clock = clock;
        this.properties = properties;
        this.soc = properties.initialSoc();
        this.workMode = properties.initialMode();
        this.lastTick = clock.instant();
        this.day = LocalDate.now(clock);
        tick();
    }

    // ------------------------------------------------------------------ model

    public synchronized void tick() {
        Instant now = clock.instant();
        double hours = Math.max(0, Duration.between(lastTick, now).toMillis() / 3_600_000.0);
        lastTick = now;

        LocalDate today = LocalDate.now(clock);
        if (!today.equals(day)) {
            day = today;
            dailyYield = dailyExport = dailyImport = dailyCharged = dailyDischarged = 0;
        }

        if (remoteKind != null && remoteKind != RemoteKind.SOC_TARGET && remoteUntil != null && !now.isBefore(remoteUntil)) {
            endRemote("duration elapsed");
        }

        ZonedDateTime local = now.atZone(clock.getZone());
        double hourOfDay = local.getHour() + local.getMinute() / 60.0;

        // Sun between 6 and 18, a little lower in winter, with slow passing clouds.
        double sun = Math.max(0, Math.sin(Math.PI * (hourOfDay - 6) / 12));
        int month = local.getMonthValue();
        double season = month >= 4 && month <= 9 ? 1.0 : 0.45;
        double clouds = 0.75 + 0.25 * Math.sin(local.getDayOfYear() * 1.7 + hourOfDay / 3);
        pv = properties.pvPeakWatts() * 0.85 * sun * season * clouds;
        load = properties.baseLoadWatts() + 350 * Math.max(0, Math.sin(Math.PI * (hourOfDay - 16) / 6));

        double surplus = pv - load;
        double wanted;

        if (remoteKind == RemoteKind.SELF_CONSUME) {
            wanted = surplus;
        } else if (remoteKind == RemoteKind.CHARGE_ONLY) {
            wanted = Math.max(0, surplus);
        } else if (remoteKind == RemoteKind.PUSH_ZERO) {
            wanted = 0;
        } else if (remoteKind != null) {
            wanted = remoteBatteryPower;
        } else {
            wanted = switch (workMode) {
                case SELF_USE -> surplus;
                case FEED_IN_PRIORITY -> surplus > 0 ? Math.max(0, surplus - exportLimit) : surplus;
                case BACKUP -> Math.max(0, surplus);
                case MANUAL -> switch (manualMode) {
                    case FORCE_CHARGE -> MAX_BATTERY_POWER;
                    case FORCE_DISCHARGE -> -MAX_BATTERY_POWER;
                    case STOP_CHARGE_DISCHARGE -> 0;
                };
            };
        }

        wanted = Math.max(-MAX_BATTERY_POWER, Math.min(MAX_BATTERY_POWER, wanted));
        if (wanted > 0 && soc >= 100) wanted = 0;
        if (wanted < 0 && soc <= MIN_SOC) wanted = 0;
        battery = wanted;

        grid = pv - load - battery;
        if (grid > exportLimit) {
            // The inverter curtails PV to keep the meter at the limit.
            pv -= grid - exportLimit;
            grid = exportLimit;
        }

        double capacityWh = properties.batteryCapacityKwh() * 1000;
        soc = Math.max(0, Math.min(100, soc + battery * hours / capacityWh * 100));

        dailyYield += pv * hours / 1000;
        dailyExport += Math.max(0, grid) * hours / 1000;
        dailyImport += Math.max(0, -grid) * hours / 1000;
        dailyCharged += Math.max(0, battery) * hours / 1000;
        dailyDischarged += Math.max(0, -battery) * hours / 1000;

        if (remoteKind == RemoteKind.SOC_TARGET
                && ((remoteBatteryPower > 0 && soc >= remoteTargetSoc) || (remoteBatteryPower < 0 && soc <= remoteTargetSoc))) {
            endRemote("target SOC reached");
        }
    }

    private void endRemote(String reason) {
        log.info("Simulator | remote control ended: {}", reason);
        remoteKind = null;
        remoteBatteryPower = 0;
        remoteUntil = null;
    }

    // ------------------------------------------------------------------ commands

    public synchronized void setWorkMode(WorkMode mode) {
        tick();
        log.info("Simulator | work mode {} -> {}", workMode, mode);
        workMode = mode;
    }

    public synchronized void setManualMode(ManualMode mode) {
        tick();
        manualMode = mode;
    }

    public synchronized void setExportLimit(int watts) {
        tick();
        log.info("Simulator | export limit {} -> {} W", exportLimit, watts);
        exportLimit = watts;
    }

    /** @param batteryWatts positive discharges (cloud push power convention) */
    public synchronized void pushPower(int batteryWatts, Duration duration) {
        tick();
        if (batteryWatts == 0 && duration.toSeconds() <= 1) {
            endRemote("exit transition");
            return;
        }
        remoteKind = RemoteKind.PUSH_POWER;
        remoteBatteryPower = -batteryWatts;
        remoteUntil = clock.instant().plus(duration);
        log.info("Simulator | push power {} W until {}", batteryWatts, remoteUntil);
    }

    /** @param acWatts positive charges */
    public synchronized void socTarget(int targetSoc, int acWatts) {
        tick();
        remoteKind = RemoteKind.SOC_TARGET;
        remoteBatteryPower = acWatts;
        remoteTargetSoc = targetSoc;
        remoteUntil = null;
        log.info("Simulator | SOC target {} % at {} W", targetSoc, acWatts);
    }

    /** Remote control modes 5-7, which carry no power target. */
    public synchronized void vppMode(RemoteKind kind, Duration duration) {
        tick();
        remoteKind = kind;
        remoteBatteryPower = 0;
        remoteUntil = clock.instant().plus(duration);
        log.info("Simulator | remote control {} until {}", kind, remoteUntil);
    }

    public synchronized void exitRemoteControl() {
        tick();
        endRemote("exit requested");
    }

    public synchronized void unlock(int password) {
        unlocked = password == 2014;
    }

    // ------------------------------------------------------------------ state

    public synchronized boolean isUnlocked() { return unlocked; }
    public synchronized int soc() { tick(); return (int) Math.round(soc); }
    public synchronized void setSoc(double value) { soc = value; }
    public synchronized WorkMode workMode() { return workMode; }
    public synchronized ManualMode manualMode() { return manualMode; }
    public synchronized int exportLimit() { return exportLimit; }
    public synchronized boolean remoteActive() { tick(); return remoteKind != null; }
    public synchronized RemoteKind remoteKind() { return remoteKind; }
    public synchronized double pv() { tick(); return pv; }
    public synchronized double load() { return load; }
    public synchronized double battery() { return battery; }
    public synchronized double grid() { return grid; }
    public synchronized double inverterPower() { return pv - battery; }
    public synchronized double dailyYield() { return dailyYield; }
    public synchronized double dailyExport() { return dailyExport; }
    public synchronized double dailyImport() { return dailyImport; }
    public synchronized double dailyCharged() { return dailyCharged; }
    public synchronized double dailyDischarged() { return dailyDischarged; }

    public synchronized int deviceStatus() {
        tick();
        if (remoteKind != null) {
            return switch (remoteKind) {
                case PUSH_POWER -> DeviceStatus.REMOTE_PUSH_POWER;
                case SOC_TARGET -> DeviceStatus.REMOTE_SOC_TARGET;
                case PUSH_ZERO -> DeviceStatus.REMOTE_PUSH_ZERO;
                case SELF_CONSUME -> DeviceStatus.REMOTE_SELF_CONSUME;
                case CHARGE_ONLY -> DeviceStatus.REMOTE_CHARGE_ONLY;
            };
        }
        return switch (workMode) {
            case SELF_USE -> DeviceStatus.SELF_USE;
            case FEED_IN_PRIORITY -> DeviceStatus.FEED_IN_PRIORITY;
            case BACKUP -> DeviceStatus.BACK_UP;
            case MANUAL -> DeviceStatus.FORCE_TIME_USE;
        };
    }

    /** Value of the Modbus {@code ModbusPowerControl} register. */
    public synchronized int remoteControlRegister() {
        tick();
        if (remoteKind == null) return 0;
        return switch (remoteKind) {
            case SOC_TARGET -> 3;
            case PUSH_POWER -> 4;
            case PUSH_ZERO -> 5;
            case SELF_CONSUME -> 6;
            case CHARGE_ONLY -> 7;
        };
    }
}
