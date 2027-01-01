package me.firestone82.solaxmanager.report.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import me.firestone82.solaxmanager.report.ReportProperties;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Entities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mails the report (and its failures) through {@code spring.mail}. Each recipient gets an
 * email of their own, rendered from the template of their language. Taken over from
 * SolaxStatistics: {{name}} is a value, {@code <!--{{#rows}}-->...<!--{{/rows}}-->} repeats
 * for each row and {@code <!--{{^rows}}-->...<!--{{/rows}}-->} shows when there are none.
 * Numbers and dates are formatted for the template's {@code <html lang>} and its
 * {@code <title>} is the subject.
 */
@Service
public class ReportMailer {

    private static final Logger log = LoggerFactory.getLogger(ReportMailer.class);

    private static final String TEMPLATES = "report/";
    public static final String ENGLISH = "energy-report.html";
    public static final String CZECH = "energy-report-cs.html";
    private static final Pattern SECTION = Pattern.compile("<!--\\{\\{([#^])(\\w+)}}-->(.*?)<!--\\{\\{/\\2}}-->", Pattern.DOTALL);

    private final ObjectProvider<JavaMailSender> mailSender;
    private final ReportProperties.Mail properties;

    public ReportMailer(ObjectProvider<JavaMailSender> mailSender, ReportProperties properties) {
        this.mailSender = mailSender;
        this.properties = properties.mail();
    }

    /** Whether reports are to be mailed and there is a mail server to do it. */
    public boolean enabled() {
        return properties.enabled() && mailSender.getIfAvailable() != null && !properties.validRecipients().isEmpty();
    }

    /** Whether the template is one a report can be mailed in. */
    public static boolean isReportTemplate(String template) {
        return ENGLISH.equals(template) || CZECH.equals(template);
    }

    /**
     * Who has the report and who does not.
     *
     * @param error why the last one failed, null when none did
     */
    public record Delivery(List<ReportProperties.Recipient> delivered, List<ReportProperties.Recipient> undelivered, String error) {
    }

    /**
     * Mails the report to each recipient in their template. The ones it did not reach for a
     * reason that may pass are tried again, after the others. Never throws for a failed email.
     *
     * @param progress told before the first email and after each one delivered
     */
    public Delivery sendReport(List<ReportProperties.Recipient> recipients, Map<String, Object> variables, List<Path> attachments,
                               Consumer<Delivery> progress) {
        List<ReportProperties.Recipient> delivered = new ArrayList<>();
        List<ReportProperties.Recipient> undelivered = new ArrayList<>(recipients);
        List<ReportProperties.Recipient> queue = List.copyOf(recipients);
        Map<String, Rendered> rendered = new HashMap<>();
        String error = null;
        progress.accept(new Delivery(List.copyOf(delivered), List.copyOf(undelivered), null));

        for (int attempt = 1; !queue.isEmpty(); attempt++) {
            List<ReportProperties.Recipient> again = new ArrayList<>();
            for (ReportProperties.Recipient recipient : queue) {
                String address = recipient.address().trim();
                String template = recipient.template() == null || recipient.template().isBlank() ? ENGLISH : recipient.template();
                try {
                    send(address, rendered.computeIfAbsent(template, t -> render(t, variables, "FVE - Monthly report")), attachments);
                } catch (Exception e) {
                    boolean retry = attempt < properties.attempts() && mayPass(e);
                    log.error("Report | email to {} failed (attempt {} of {}{}): {}", address, attempt, properties.attempts(),
                            retry ? ", will be tried again" : "", e.getMessage());
                    error = e.getMessage();
                    if (retry) again.add(recipient);
                    continue;
                }
                delivered.add(recipient);
                undelivered.remove(recipient);
                progress.accept(new Delivery(List.copyOf(delivered), List.copyOf(undelivered), null));
            }
            queue = again;
            if (!queue.isEmpty() && !pause()) break;
        }
        return new Delivery(List.copyOf(delivered), List.copyOf(undelivered), undelivered.isEmpty() ? null : error);
    }

    private boolean pause() {
        try {
            Thread.sleep(properties.retryDelay());
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** A broken connection or a temporary (4xx) refusal; a wrong password or address stays wrong. */
    private static boolean mayPass(Throwable failure) {
        if (failure instanceof MailSendException e) {
            for (Exception message : e.getMessageExceptions()) {
                if (mayPass(message)) return true;
            }
        }
        for (Throwable e = failure; e != null; e = e.getCause()) {
            int code = switch (e) {
                case SMTPSendFailedException smtp -> smtp.getReturnCode();
                case SMTPAddressFailedException smtp -> smtp.getReturnCode();
                case SMTPSenderFailedException smtp -> smtp.getReturnCode();
                default -> 0;
            };
            if (e instanceof IOException || code >= 400 && code < 500) return true;
        }
        return false;
    }

    /**
     * Tells the error recipients the report could not be made, in Czech for one who gets the
     * Czech report. Never throws - a failure to send is only logged.
     *
     * @param variables per language ("cs", "en")
     */
    public int sendError(Map<String, Map<String, Object>> variables, List<Path> attachments) {
        if (mailSender.getIfAvailable() == null) {
            log.warn("Report | no mail server (spring.mail.host), the error is not mailed");
            return 0;
        }
        int sent = 0;
        for (String address : properties.errorAddresses()) {
            boolean czech = properties.validRecipients().stream()
                    .anyMatch(r -> r.address().trim().equalsIgnoreCase(address.trim()) && r.template() != null && r.template().contains("-cs"));
            try {
                Rendered email = render(czech ? "report-error-cs.html" : "report-error.html", variables.get(czech ? "cs" : "en"), "FVE - Monthly report failed");
                send(address.trim(), email, attachments);
                sent++;
            } catch (Exception e) {
                log.error("Report | the error email to {} failed: {}", address, e.getMessage());
            }
        }
        return sent;
    }

    Rendered render(String template, Map<String, Object> variables, String defaultSubject) {
        String html;
        try {
            html = StreamUtils.copyToString(new ClassPathResource(TEMPLATES + template).getInputStream(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Šablona e-mailu " + template + " nejde načíst", e);
        }

        Element root = Jsoup.parse(html).selectFirst("html");
        String language = root != null ? root.attr("lang") : "";
        Locale locale = Locale.forLanguageTag(language.isBlank() ? "en" : language);

        html = sections(html, variables, locale);
        html = values(html, variables, locale);
        String title = Jsoup.parse(html).title();
        return new Rendered(title.isBlank() ? defaultSubject : title, html);
    }

    private static String sections(String html, Map<String, Object> variables, Locale locale) {
        Matcher matcher = SECTION.matcher(html);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            boolean inverted = matcher.group(1).equals("^");
            List<?> rows = switch (variables.get(matcher.group(2))) {
                case List<?> list -> list;
                case Boolean enabled when enabled -> List.of(Map.of());
                case null, default -> List.of();
            };
            StringBuilder rendered = new StringBuilder();
            if (inverted && rows.isEmpty()) {
                rendered.append(matcher.group(3));
            } else if (!inverted) {
                for (Object row : rows) {
                    rendered.append(values(matcher.group(3), row instanceof Map<?, ?> map ? map : Map.of(), locale));
                }
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(rendered.toString()));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static String values(String html, Map<?, ?> values, Locale locale) {
        for (Map.Entry<?, ?> entry : values.entrySet()) {
            if (!(entry.getValue() instanceof List<?>)) {
                html = html.replace("{{" + entry.getKey() + "}}", format(entry.getValue(), locale));
            }
        }
        return html;
    }

    private static String format(Object value, Locale locale) {
        return switch (value) {
            case Double number -> {
                NumberFormat format = NumberFormat.getNumberInstance(locale);
                format.setGroupingUsed(false);
                format.setMaximumFractionDigits(3);
                yield format.format(number);
            }
            case LocalDate date -> date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale));
            case null -> "";
            default -> Entities.escape(value.toString());
        };
    }

    private void send(String address, Rendered email, List<Path> attachments) throws MessagingException {
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null) {
            throw new MessagingException("Není nastavený poštovní server (spring.mail.host)");
        }
        MimeMessage message = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
        helper.setTo(address);
        try {
            helper.setFrom(properties.sender(), properties.senderName());
        } catch (UnsupportedEncodingException e) {
            helper.setFrom(properties.sender());
        }
        helper.setSubject(email.subject());
        helper.setText(email.html(), true);
        for (Path attachment : attachments) {
            helper.addAttachment(attachment.getFileName().toString(), attachment.toFile());
        }
        sender.send(message);
        log.info("Report | '{}' sent to {}", email.subject(), address);
    }

    record Rendered(String subject, String html) {
    }
}
