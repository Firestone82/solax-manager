package me.firestone82.solaxmanager.automation.core;

import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;

/**
 * Common plumbing: the on/off switch and a run wrapper that turns an unexpected exception into
 * a failed entry in the activity history instead of a silent scheduler stack trace.
 */
public abstract class AbstractModule implements AutomationModule {

    protected final Logger log = LoggerFactory.getLogger(getClass());

    protected final ModuleStateService moduleState;
    protected final ActionLog actions;
    protected final Clock clock;

    protected AbstractModule(ModuleStateService moduleState, ActionLog actions, Clock clock) {
        this.moduleState = moduleState;
        this.actions = actions;
        this.clock = clock;
    }

    protected abstract boolean configuredEnabled();

    @Override
    public boolean isEnabled() {
        return moduleState.isEnabled(id(), configuredEnabled());
    }

    protected ZonedDateTime now() {
        return ZonedDateTime.now(clock);
    }

    protected LocalDate today() {
        return LocalDate.now(clock);
    }

    /** When a cron expression fires within the given hour today, as HH:mm. */
    protected String at(String cron, int hour) {
        ZonedDateTime next = org.springframework.scheduling.support.CronExpression.parse(cron)
                .next(today().atTime(hour, 0).atZone(clock.getZone()).minusSeconds(1));
        if (next == null || next.getHour() != hour) {
            return String.format("%02d:00", hour);
        }
        return String.format("%02d:%02d", next.getHour(), next.getMinute());
    }

    /** Runs a scheduled check if the module is enabled. */
    protected void run(String what, Runnable check) {
        if (!isEnabled()) {
            log.debug("[{}] {} skipped - module disabled", id(), what);
            return;
        }

        try {
            check.run();
        } catch (Exception e) {
            log.error("[{}] {} failed", id(), what, e);
            actions.failed(id(), ActionType.ERROR, what + " selhala", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
