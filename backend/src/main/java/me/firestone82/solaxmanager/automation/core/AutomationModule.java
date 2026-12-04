package me.firestone82.solaxmanager.automation.core;

import java.time.LocalDate;
import java.util.List;

/**
 * An independent piece of automation with its own configuration section and on/off switch.
 */
public interface AutomationModule {

    /** Stable identifier - also the {@code origin} of what the module changes. */
    String id();

    String name();

    String description();

    boolean isEnabled();

    /** What the module plans to do on the given day. */
    List<PlannedAction> plannedActions(LocalDate day);

    /** Single configuration values the module decides on, shown as boxes. */
    List<Fact> facts();

    /** Schedules and decision rules, shown as tables. */
    List<Table> tables();

    record Fact(String label, String value) {
    }

    /**
     * @param note optional line under the table
     */
    record Table(String title, List<String> columns, List<List<String>> rows, String note) {

        public static Table of(String title, List<String> columns, List<List<String>> rows) {
            return new Table(title, columns, rows, null);
        }
    }
}
