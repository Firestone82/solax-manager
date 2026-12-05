package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.inverter.control.DeliveryCheck.Verdict;
import me.firestone82.solaxmanager.inverter.model.Transport;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class DeliveryCheckTest {

    private static final Instant SENT = Instant.parse("2026-12-04T21:34:11Z");
    private static final Duration TIMEOUT = Duration.ofMinutes(3);
    private static final int RESERVE = 40;

    @Test
    void aChargingBatteryConfirmsTheSession() {
        assertThat(judge(charge(5000), 3537, 18, 1, SENT.plusSeconds(30))).isEqualTo(Verdict.DELIVERED);
        // idle drift is not charging
        assertThat(judge(charge(5000), 23, 18, 1, SENT.plusSeconds(30))).isEqualTo(Verdict.WAIT);
    }

    @Test
    void aBatteryThatDoesNotMoveGetsTheCommandOnceMoreThenAWarning() {
        // what happened on 4 December at night: remote control taken, battery at 0 W
        assertThat(judge(charge(5000), 0, 20, 1, SENT.plus(Duration.ofMinutes(2)))).isEqualTo(Verdict.WAIT);
        assertThat(judge(charge(5000), 0, 20, 1, SENT.plus(TIMEOUT))).isEqualTo(Verdict.RESEND);
        assertThat(judge(charge(5000), -23, 20, 2, SENT.plus(TIMEOUT))).isEqualTo(Verdict.GIVE_UP);
    }

    @Test
    void sellingWantsTheBatteryToDischarge() {
        RemoteSession selling = session(RemoteSession.Kind.DISCHARGE, 4600);
        assertThat(judge(selling, -4500, 80, 1, SENT.plusSeconds(60))).isEqualTo(Verdict.DELIVERED);
        assertThat(judge(selling, 900, 80, 1, SENT.plus(TIMEOUT))).isEqualTo(Verdict.RESEND);
    }

    @Test
    void aFullBatteryOrOneAtTheReserveIsNotAFailure() {
        assertThat(judge(charge(3000), 0, 99, 1, SENT.plus(TIMEOUT))).isEqualTo(Verdict.NOT_APPLICABLE);
        assertThat(judge(session(RemoteSession.Kind.DISCHARGE, 3000), 0, 41, 1, SENT.plus(TIMEOUT)))
                .isEqualTo(Verdict.NOT_APPLICABLE);
    }

    @Test
    void withoutAReadingNothingIsDecided() {
        assertThat(judge(charge(3000), null, 20, 1, SENT.plus(Duration.ofHours(1)))).isEqualTo(Verdict.WAIT);
    }

    @Test
    void aSmallSessionNeedsLessToCount() {
        assertThat(DeliveryCheck.threshold(5000)).isEqualTo(300);
        assertThat(DeliveryCheck.threshold(600)).isEqualTo(150);
        assertThat(DeliveryCheck.threshold(200)).isEqualTo(100);
    }

    private static Verdict judge(RemoteSession session, Integer watts, Integer soc, int attempts, Instant now) {
        return DeliveryCheck.judge(session, watts, soc, RESERVE, attempts, SENT, now, TIMEOUT);
    }

    private static RemoteSession charge(int power) {
        return session(RemoteSession.Kind.CHARGE, power);
    }

    private static RemoteSession session(RemoteSession.Kind kind, int power) {
        return new RemoteSession(1, kind, Transport.CLOUD, "manual", SENT, SENT.plus(Duration.ofHours(1)), null, power,
                null, RemoteSession.State.ACTIVE, null, null, null, false);
    }
}
