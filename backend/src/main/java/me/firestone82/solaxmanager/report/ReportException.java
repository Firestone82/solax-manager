package me.firestone82.solaxmanager.report;

import java.nio.file.Path;

/**
 * The monthly report could not be made. Says at which step, so the error mail and the
 * dashboard can tell whether a portal, the prices or the mail failed.
 */
public class ReportException extends RuntimeException {

    public enum Step {
        METER("ČEZ – data elektroměru", "ČEZ meter data"),
        INVERTER("SolaX – historie střídače", "SolaX inverter history"),
        PRICES("Spotové ceny", "Spot prices"),
        CALCULATION("Výpočet", "Calculation"),
        EXPORT("Uložení souborů", "Saving the files"),
        MAIL("Odeslání e-mailu", "Sending the email");

        private final String czech;
        private final String english;

        Step(String czech, String english) {
            this.czech = czech;
            this.english = english;
        }

        public String label(boolean czechLanguage) {
            return czechLanguage ? czech : english;
        }
    }

    private final Step step;
    private final transient Path screenshot;

    public ReportException(Step step, String message, Throwable cause, Path screenshot) {
        super(message, cause);
        this.step = step;
        this.screenshot = screenshot;
    }

    public ReportException(Step step, String message, Throwable cause) {
        this(step, message, cause, null);
    }

    public ReportException(Step step, String message) {
        this(step, message, null, null);
    }

    public Step step() {
        return step;
    }

    /** The page a portal stopped on, when it was a browser that failed. */
    public Path screenshot() {
        return screenshot;
    }
}
