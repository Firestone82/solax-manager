package me.firestone82.solaxmanager.report;

import java.time.Instant;
import java.time.YearMonth;

/**
 * One attempt at a month's report.
 *
 * @param step       where it failed
 * @param emailsSent how many report emails went out
 */
public record ReportRun(long id, YearMonth month, Trigger trigger, boolean email, Instant startedAt, Instant finishedAt,
                        Status status, ReportException.Step step, String message, int emailsSent) {

    public enum Status {RUNNING, OK, FAILED}

    public enum Trigger {
        SCHEDULE("plán", "schedule"),
        CATCH_UP("dohnání po startu", "catch-up after a restart"),
        MANUAL("ručně z nástěnky", "manually from the dashboard");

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
