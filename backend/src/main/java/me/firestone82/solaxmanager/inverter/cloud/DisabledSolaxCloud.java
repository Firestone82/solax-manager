package me.firestone82.solaxmanager.inverter.cloud;

import me.firestone82.solaxmanager.inverter.model.WorkMode;

import java.time.Duration;
import java.util.Optional;

/** Stands in when {@code solax.cloud.mode=DISABLED} or the credentials are missing. */
public class DisabledSolaxCloud implements SolaxCloud {

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public Optional<CloudReading> read() {
        return Optional.empty();
    }

    @Override
    public boolean setWorkMode(WorkMode mode) {
        return false;
    }

    @Override
    public boolean setExportLimit(int watts) {
        return false;
    }

    @Override
    public boolean pushPower(int batteryWatts, Duration duration) {
        return false;
    }

    @Override
    public boolean socTarget(int targetSoc, int acWatts) {
        return false;
    }

    @Override
    public boolean exitRemoteControl() {
        return false;
    }

    @Override
    public boolean vppMode(VppMode mode, Duration duration) {
        return false;
    }
}
