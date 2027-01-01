package me.firestone82.solaxmanager.report.mail;

import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.List;
import java.util.Map;

/** Lets the tests render a template without a mail server. */
public final class ReportMailerAccess {

    private ReportMailerAccess() {
    }

    /** Mails the report to the test recipients, without an attachment. */
    public static ReportMailer.Delivery send(JavaMailSender sender, Map<String, Object> variables) {
        var beans = new StaticListableBeanFactory(Map.of("mailSender", sender));
        var properties = me.firestone82.solaxmanager.report.ReportPropertiesAccess.properties();
        return new ReportMailer(beans.getBeanProvider(JavaMailSender.class), properties)
                .sendReport(properties.mail().validRecipients(), variables, List.of(), d -> { });
    }

    public record Email(String subject, String html) {
    }

    public static Email render(String template, Map<String, Object> variables) {
        ReportMailer.Rendered rendered = new ReportMailer(null, me.firestone82.solaxmanager.report.ReportPropertiesAccess.properties()).render(template, variables, "fallback");
        return new Email(rendered.subject(), rendered.html());
    }
}
