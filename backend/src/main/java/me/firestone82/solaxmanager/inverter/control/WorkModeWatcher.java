package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import me.firestone82.solaxmanager.common.Origin;
import me.firestone82.solaxmanager.inverter.model.InverterSnapshot;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Optional;

/**
 * The work mode can also be changed in the SolaX app, on the inverter's own panel or by a
 * schedule stored on it, and none of that announces itself. This reads the mode back and
 * records a change this application did not make, so it shows in the activity list and on
 * the day's mode band. It only records - nothing reacts to it.
 */
@Component
public class WorkModeWatcher {

    private final InverterService inverter;
    private final ModeChangeRepository modeChanges;
    private final ActionLog actions;
    private final Clock clock;

    private volatile WorkMode lastSeen;

    public WorkModeWatcher(InverterService inverter, ModeChangeRepository modeChanges, ActionLog actions, Clock clock) {
        this.inverter = inverter;
        this.modeChanges = modeChanges;
        this.actions = actions;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${solax.control.watch-interval}", initialDelayString = "PT15S")
    public void check() {
        InverterSnapshot snapshot = inverter.snapshot();
        WorkMode mode = snapshot.workMode();

        if (mode == null) {
            return;
        }

        WorkMode previous = lastSeen;
        lastSeen = mode;

        if (previous == null) {
            recordStartingMode(mode);
            return;
        }

        if (previous == mode || inverter.isOwnWrite(mode)) {
            return;
        }

        modeChanges.insert(clock.instant(), previous, mode, Origin.INVERTER, null);
        actions.changed(Origin.INVERTER, ActionType.MODE_CHANGE, "Režim změněn mimo aplikaci: " + previous.label() + " → " + mode.label(),
                "změna z aplikace SolaX, displeje střídače nebo plánu uloženého ve střídači");
    }

    /**
     * The first reading after a start. When it differs from the last recorded change (or there
     * is none yet), the mode is recorded as found now - not back-dated, since nobody knows when
     * it changed while the application was not running.
     */
    private void recordStartingMode(WorkMode mode) {
        Optional<ModeChange> last = modeChanges.last();
        if (last.isPresent() && last.get().to() == mode) {
            return;
        }

        WorkMode recorded = last.map(ModeChange::to).orElse(null);
        modeChanges.insert(clock.instant(), recorded, mode, Origin.SYSTEM, null);
        actions.changed(Origin.SYSTEM, ActionType.MODE_CHANGE, "Režim zjištěn při startu: " + mode.label(),
                recorded == null ? "první záznam režimu" : "poslední zaznamenaný režim byl " + recorded.label()
                        + " - změnil se, když aplikace neběžela");
    }
}
