package me.firestone82.solaxmanager.report;

/** The test report settings, for the tests of other packages. */
public final class ReportPropertiesAccess {

    private ReportPropertiesAccess() {
    }

    public static ReportProperties properties() {
        return TestReports.properties("target/report-test");
    }
}
