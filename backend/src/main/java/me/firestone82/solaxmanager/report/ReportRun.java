package me.firestone82.solaxmanager.report;

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;

/**
 * One attempt at a month's report.
 *
 * @param step        where it failed
 * @param emailsSent  how many report emails went out
 * @param delivered   who got the report
 * @param undelivered who was to get it and did not; both lists are empty in runs older than them
 */
public record ReportRun(long id, YearMonth month, Trigger trigger, boolean email, Instant startedAt, Instant finishedAt,
                        Status status, ReportException.Step step, String message, int emailsSent,
                        List<ReportProperties.Recipient> delivered, List<ReportProperties.Recipient> undelivered) {

    /** The run without the addresses, for a dashboard that only shows. */
    public ReportRun withoutAddresses() {
        return new ReportRun(id, month, trigger, email, startedAt, finishedAt, status, step, message, emailsSent, List.of(), List.of());
    }

    public enum Status {RUNNING, OK, FAILED}

    public enum Trigger {
        SCHEDULE("plán", "schedule"),
        CATCH_UP("dohnání po startu", "catch-up after a restart"),
        MANUAL("ručně z nástěnky", "manually from the dashboard"),
        /** A report made before, only mailed. */
        SEND("odeslání z nástěnky", "sent from the dashboard");

        private final String czech;
        private final String english;

        Trigger(String czech, String english) {
            this.czech = czech;
            this.english = english;
        }

        public String label(boolean czechLanguage) {
            return czechLanguage ? czech : english;
        }
    }
}
