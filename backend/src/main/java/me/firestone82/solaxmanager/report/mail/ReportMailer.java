package me.firestone82.solaxmanager.report.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import me.firestone82.solaxmanager.report.ReportProperties;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Entities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.MailException;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

    /**
     * Mails the report to every recipient in their template.
     *
     * @return how many emails went out; throws only when none did
     */
    public int sendReport(Map<String, Object> variables, List<Path> attachments) {
        Map<String, List<String>> byTemplate = new LinkedHashMap<>();
        for (ReportProperties.Recipient r : properties.validRecipients()) {
            String template = r.template() == null || r.template().isBlank() ? "energy-report.html" : r.template();
            byTemplate.computeIfAbsent(template, t -> new ArrayList<>()).add(r.address().trim());
        }

        int sent = 0;
        Exception failure = null;
        for (Map.Entry<String, List<String>> entry : byTemplate.entrySet()) {
            Rendered email = render(entry.getKey(), variables, "FVE - Monthly report");
            for (String address : entry.getValue()) {
                try {
                    send(address, email, attachments);
                    sent++;
                } catch (MessagingException | MailException e) {
                    log.error("Report | email to {} failed: {}", address, e.getMessage());
                    failure = e;
                }
            }
        }
        if (sent == 0 && failure != null) {
            throw new IllegalStateException("E-mail se nepodařilo odeslat: " + failure.getMessage(), failure);
        }
        return sent;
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
