package me.firestone82.solaxmanager.report;

import jakarta.mail.Address;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import me.firestone82.solaxmanager.IntegrationTestBase;
import me.firestone82.solaxmanager.report.model.InverterEntry;
import me.firestone82.solaxmanager.report.model.MeterEntry;
import me.firestone82.solaxmanager.report.model.SpotPrice;
import me.firestone82.solaxmanager.report.source.CezScraper;
import me.firestone82.solaxmanager.report.source.OtePriceScraper;
import me.firestone82.solaxmanager.report.source.SolaxPortalScraper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.net.SocketException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "report.mail.enabled=true",
        "report.mail.sender=fve@example.com",
        "report.mail.recipients[0].address=pavel@example.com",
        "report.mail.recipients[0].template=energy-report.html",
        "report.mail.recipients[1].address=rodina@example.com",
        "report.mail.recipients[1].template=energy-report-cs.html",
        "report.mail.retry-delay=0s",
        "report.solax-portal.username=user",
        "report.cez.username=user"
})
class MonthlyReportIT extends IntegrationTestBase {

    private static final YearMonth MONTH = YearMonth.of(2026, 10);

    @Autowired
    MockMvc mvc;

    @Autowired
    ReportFiles files;

    @Autowired
    ReportProperties properties;

    @Autowired
    MonthlyReportService reports;

    @Autowired
    ReportRunRepository runs;

    @Autowired
    Environment environment;

    @MockitoBean
    JavaMailSender mail;

    @MockitoBean
    CezScraper cez;

    @MockitoBean
    SolaxPortalScraper solax;

    @MockitoBean
    OtePriceScraper ote;

    @BeforeEach
    void mailServer() throws Exception {
        when(mail.createMimeMessage()).thenAnswer(invocation -> new MimeMessage((Session) null));
        jdbc.sql("DELETE FROM report_run").update();
        for (var month : List.of(MONTH, YearMonth.of(2026, 12))) {
            for (var file : List.of(files.meterCsv(month), files.inverterCsv(month), files.pricesCsv(month),
                    files.summaryJson(month), files.detailJson(month), files.summaryExcel(month))) {
                Files.deleteIfExists(file);
            }
        }
    }

    @Test
    void bindsTheHistoricalAndDecemberTariffsFromConfiguration() {
        assertThat(properties.tariff().second(YearMonth.of(2026, 11)).netMetering()).isTrue();
        var december = properties.tariff().second(YearMonth.of(2026, 12));
        assertThat(december.netMetering()).isFalse();
        assertThat(december.dayPrice()).isEqualTo(5.0);
        assertThat(december.nightPrice()).isEqualTo(3.5);
        assertThat(december.exportPrice()).isEqualTo(0.65);
    }

    @Test
    void aMailServerThatStopsAnsweringIsGivenUpOn() {
        var mailServer = Binder.get(environment).bind("spring.mail", MailProperties.class).get();
        assertThat(mailServer.getProperties())
                .containsEntry("mail.smtp.connectiontimeout", "15000")
                .containsEntry("mail.smtp.writetimeout", "60000")
                .containsEntry("mail.smtps.timeout", "60000");
    }

    @Test
    void publishesTheDecemberTotalsAndWorkbookWithoutAMonthlySurcharge() throws Exception {
        var december = YearMonth.of(2026, 12);
        var night = december.atDay(1).atTime(2, 0);
        var day = night.withHour(12);
        when(cez.scrape(december)).thenReturn(List.of(
                new MeterEntry(night.plusMinutes(15), 0, 0),
                new MeterEntry(day.plusMinutes(15), 0, 0)));
        when(solax.scrape(december)).thenReturn(List.of(
                new InverterEntry(night.plusMinutes(5), 0, 0, 0.001, 0.001),
                new InverterEntry(day.plusMinutes(5), 0, 0.001, 0.002, 0.002)));
        when(ote.scrape(december)).thenReturn(List.of(
                new SpotPrice(night, 0, 0), new SpotPrice(day, 0, 0)));

        // Run the same worker as the scheduler without depending on the wall-clock date.
        var id = runs.start(december, ReportRun.Trigger.SCHEDULE, false, Instant.now());
        reports.make(id, december, false, ReportRun.Trigger.SCHEDULE);

        assertThat(runs.find(id).orElseThrow().status()).isEqualTo(ReportRun.Status.OK);
        mvc.perform(get("/api/reports/" + december))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total.importCostSelf").value(13.5))
                .andExpect(jsonPath("$.total.exportRevenueSelf").value(0.65))
                .andExpect(jsonPath("$.surcharge").value(0.0));
        mvc.perform(get("/api/reports/" + december + "/excel")).andExpect(status().isOk());
        verify(mail, never()).send(any(MimeMessage.class));
    }

    @Test
    void aMonthIsDownloadedWorkedOutExportedAndMailed() throws Exception {
        when(cez.scrape(MONTH)).thenReturn(meter());
        when(solax.scrape(MONTH)).thenReturn(inverter());
        when(ote.scrape(MONTH)).thenReturn(prices());

        post("/api/reports/" + MONTH + "/run", "{\"email\":true}")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RUNNING"));
        awaitRunEnds();

        mvc.perform(get("/api/reports"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runs[0].status").value("OK"))
                .andExpect(jsonPath("$.runs[0].emailsSent").value(2))
                .andExpect(jsonPath("$.months[0].month").value(MONTH.toString()))
                .andExpect(jsonPath("$.months[0].surcharge").isNumber())
                .andExpect(jsonPath("$.months[0].excel").value(true));
        mvc.perform(get("/api/reports/" + MONTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daily.length()").value(2))
                .andExpect(jsonPath("$.surcharge").isNumber())
                .andExpect(jsonPath("$.bestExportDays[0].rank").value(1));
        mvc.perform(get("/api/reports/" + MONTH + "/excel")).andExpect(status().isOk());

        // downloaded data is kept, the next run needs no portal
        assertThat(files.meterCsv(MONTH)).exists();
        assertThat(files.summaryExcel(MONTH)).exists();

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mail, atLeastOnce()).send(sent.capture());
        List<String> to = new ArrayList<>();
        for (MimeMessage message : sent.getAllValues()) {
            Arrays.stream(message.getAllRecipients()).map(Address::toString).forEach(to::add);
        }
        assertThat(to).containsExactlyInAnyOrder("pavel@example.com", "rodina@example.com");
        assertThat(sent.getAllValues()).extracting(MimeMessage::getSubject)
                .containsExactlyInAnyOrder("FVE - Monthly report of 2026-10", "FVE - Měsíční přehled za 2026-10");
    }

    @Test
    void aFailureIsRecordedAndMailedToTheFirstRecipientOnly() throws Exception {
        when(cez.scrape(MONTH)).thenThrow(new ReportException(ReportException.Step.METER, "CEZ selhal na stránce /cas/login: přihlášení ČEZ selhalo"));

        post("/api/reports/" + MONTH + "/run", "{\"email\":true}")
                .andExpect(status().isAccepted());
        awaitRunEnds();

        mvc.perform(get("/api/reports"))
                .andExpect(jsonPath("$.runs[0].status").value("FAILED"))
                .andExpect(jsonPath("$.runs[0].step").value("METER"))
                .andExpect(jsonPath("$.runs[0].message").value("CEZ selhal na stránce /cas/login: přihlášení ČEZ selhalo"));

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mail).send(sent.capture());
        assertThat(sent.getValue().getAllRecipients()).extracting(Address::toString).containsExactly("pavel@example.com");
        assertThat(sent.getValue().getSubject()).isEqualTo("FVE - Monthly report of 2026-10 failed");
        verify(solax, never()).scrape(any());
    }

    @Test
    void theAddressThatFailedIsKeptAndCanBeSentTheReportAgain() throws Exception {
        exported();
        unreachable("pavel@example.com", new MailSendException("timed out", new MessagingException("sending", new SocketException("Connection timed out"))));

        post("/api/reports/" + MONTH + "/run", "{\"email\":true}").andExpect(status().isAccepted());
        awaitRunEnds();

        mvc.perform(get("/api/reports"))
                .andExpect(jsonPath("$.recipients.length()").value(2))
                .andExpect(jsonPath("$.runs[0].status").value("OK"))
                .andExpect(jsonPath("$.runs[0].emailsSent").value(1))
                .andExpect(jsonPath("$.runs[0].delivered[0].address").value("rodina@example.com"))
                .andExpect(jsonPath("$.runs[0].undelivered[0].address").value("pavel@example.com"));
        // three attempts at the one that failed, one at the other
        verify(mail, times(4)).send(any(MimeMessage.class));

        reachable();
        post("/api/reports/" + MONTH + "/send", "{\"recipients\":[{\"address\":\"Pavel@example.com\"}]}").andExpect(status().isAccepted());
        awaitRunEnds();

        var run = runs.latest(1).getFirst();
        assertThat(run.trigger()).isEqualTo(ReportRun.Trigger.SEND);
        assertThat(run.undelivered()).isEmpty();
        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mail).send(sent.capture());
        assertThat(sent.getValue().getAllRecipients()).extracting(Address::toString).containsExactly("pavel@example.com");
        assertThat(sent.getValue().getSubject()).isEqualTo("FVE - Monthly report of 2026-10");
    }

    @Test
    void aReportIsSentToAnotherAddressWithoutMakingItAgain() throws Exception {
        exported();
        reports.make(runs.start(MONTH, ReportRun.Trigger.MANUAL, false, Instant.now()), MONTH, false, ReportRun.Trigger.MANUAL);
        clearInvocations(cez, solax, ote);

        post("/api/reports/" + MONTH + "/send", "{\"recipients\":[{\"address\":\"new@example.com\"}]}").andExpect(status().isAccepted());
        awaitRunEnds();

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mail).send(sent.capture());
        assertThat(sent.getValue().getAllRecipients()).extracting(Address::toString).containsExactly("new@example.com");
        assertThat(sent.getValue().getSubject()).isEqualTo("FVE - Měsíční přehled za 2026-10");
        verify(cez, never()).scrape(any());
    }

    @Test
    void aSendThatReachesNobodyFailsWithoutAnErrorEmailOrPointlessRetries() throws Exception {
        exported();
        reports.make(runs.start(MONTH, ReportRun.Trigger.MANUAL, false, Instant.now()), MONTH, false, ReportRun.Trigger.MANUAL);
        unreachable("new@example.com", new MailAuthenticationException("wrong password"));

        post("/api/reports/" + MONTH + "/send", "{\"recipients\":[{\"address\":\"new@example.com\"}]}").andExpect(status().isAccepted());
        awaitRunEnds();

        var run = runs.latest(1).getFirst();
        assertThat(run.status()).isEqualTo(ReportRun.Status.FAILED);
        assertThat(run.step()).isEqualTo(ReportException.Step.MAIL);
        assertThat(run.undelivered()).extracting(ReportProperties.Recipient::address).containsExactly("new@example.com");
        verify(mail, times(1)).send(any(MimeMessage.class));
    }

    @Test
    void onlyAWholeReportIsSentAndOnlyToRealAddresses() throws Exception {
        String one = "{\"recipients\":[{\"address\":\"%s\"}]}";
        post("/api/reports/" + MONTH + "/send", one.formatted("new@example.com")).andExpect(status().isConflict());
        post("/api/reports/" + MONTH + "/send", one.formatted("a@example.com, b@example.com")).andExpect(status().isBadRequest());
        post("/api/reports/" + MONTH + "/send", "{\"recipients\":[]}").andExpect(status().isBadRequest());
        post("/api/reports/" + MONTH + "/send", "{\"recipients\":[{\"address\":\"new@example.com\",\"template\":\"../application.yml\"}]}")
                .andExpect(status().isBadRequest());
        verify(mail, never()).send(any(MimeMessage.class));
    }

    private ResultActions post(String url, String body) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void exported() {
        when(cez.scrape(MONTH)).thenReturn(meter());
        when(solax.scrape(MONTH)).thenReturn(inverter());
        when(ote.scrape(MONTH)).thenReturn(prices());
    }

    private void unreachable(String address, RuntimeException failure) {
        doAnswer(invocation -> {
            MimeMessage message = invocation.getArgument(0);
            if (message.getAllRecipients()[0].toString().equals(address)) throw failure;
            return null;
        }).when(mail).send(any(MimeMessage.class));
    }

    private void reachable() {
        doAnswer(invocation -> null).when(mail).send(any(MimeMessage.class));
        clearInvocations(mail);
    }

    @Test
    void onlyAFinishedMonthCanBeMade() throws Exception {
        clearInvocations(mail);
        post("/api/reports/" + YearMonth.now() + "/run", "{}")
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/reports/2020-01")).andExpect(status().isNotFound());
    }

    private void awaitRunEnds() {
        await().atMost(Duration.ofSeconds(20)).until(() ->
                jdbc.sql("SELECT COUNT(*) FROM report_run WHERE status = 'RUNNING'").query(Integer.class).single() == 0);
    }

    /** Two days, a quarter each: 1 kWh exported at noon on the 1st, 2 kWh on the 2nd. */
    private static List<MeterEntry> meter() {
        return List.of(
                new MeterEntry(LocalDateTime.of(2026, 10, 1, 12, 15), 0.4, 4.0),
                new MeterEntry(LocalDateTime.of(2026, 10, 2, 12, 15), 0.4, 8.0));
    }

    private static List<InverterEntry> inverter() {
        return List.of(
                new InverterEntry(LocalDateTime.of(2026, 10, 1, 12, 5), 0.002, 0.001, 0.0005, 0.0001),
                new InverterEntry(LocalDateTime.of(2026, 10, 2, 12, 5), 0.003, 0.002, 0.0005, 0.0001));
    }

    private static List<SpotPrice> prices() {
        return List.of(
                new SpotPrice(LocalDateTime.of(2026, 10, 1, 12, 0), 2500, 100),
                new SpotPrice(LocalDateTime.of(2026, 10, 2, 12, 0), 3500, 140));
    }
}
