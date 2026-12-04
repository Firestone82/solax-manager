package me.firestone82.solaxmanager.report.mail;

import java.util.Map;

/** Lets the tests render a template without a mail server. */
public final class ReportMailerAccess {

    private ReportMailerAccess() {
    }

    public record Email(String subject, String html) {
    }

    public static Email render(String template, Map<String, Object> variables) {
        ReportMailer.Rendered rendered = new ReportMailer(null, me.firestone82.solaxmanager.report.ReportPropertiesAccess.properties()).render(template, variables, "fallback");
        return new Email(rendered.subject(), rendered.html());
    }
}
