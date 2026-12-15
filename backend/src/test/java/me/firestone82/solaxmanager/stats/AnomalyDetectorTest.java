package me.firestone82.solaxmanager.stats;

import me.firestone82.solaxmanager.inverter.model.WorkMode;
import me.firestone82.solaxmanager.stats.Anomaly.Kind;
import me.firestone82.solaxmanager.stats.Anomaly.Severity;
import me.firestone82.solaxmanager.stats.AnomalyDetector.Busy;
import me.firestone82.solaxmanager.stats.AnomalyDetector.Point;
import me.firestone82.solaxmanager.stats.AnomalyDetector.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class AnomalyDetectorTest {

    static final ZoneId ZONE = ZoneId.of("Europe/Prague");
    static final LocalDate DAY = LocalDate.of(2026, 6, 10);
    static final Instant NOON = DAY.atTime(12, 0).atZone(ZONE).toInstant();
    static final double CAPACITY = 11.6;

    static final AnomalyProperties PROPERTIES = new AnomalyProperties(true, CAPACITY, Duration.ofMinutes(10),
            new AnomalyProperties.SocJump(5, Duration.ofMinutes(10)),
            new AnomalyProperties.Capacity(0.3, 10, 5),
            new AnomalyProperties.Idle(100, 300, Duration.ofMinutes(20), 95, 30),
            new AnomalyProperties.Temperature(0, 45));

    final AnomalyDetector detector = new AnomalyDetector(PROPERTIES);

    // ------------------------------------------------------------------ a day of samples

    /**
     * Builds samples a minute apart. The battery's true charge is followed in 10 s steps, so the
     * one-a-minute readings see it the way the real ones do: the power of the moment, a whole SOC.
     */
    static final class Day {
        final List<Point> points = new ArrayList<>();
        Instant time = NOON;
        double soc;
        double temperature = 25;
        double grid = 0;
        WorkMode mode = WorkMode.SELF_USE;
        Boolean remote = false;

        /** The first sample is taken at noon, by the first {@link #run}, with what is set by then. */
        Day(double soc) {
            this.soc = soc;
        }

        Day grid(double watts) {
            grid = watts;
            return this;
        }

        Day temperature(double celsius) {
            temperature = celsius;
            return this;
        }

        Day mode(WorkMode value) {
            mode = value;
            return this;
        }

        Day remote() {
            remote = true;
            return this;
        }

        /** {@code minutes} at a steady battery power, the SOC following the energy {@code speed} times as fast. */
        Day run(int minutes, double watts, double speed) {
            return run(minutes, watts, speed, null);
        }

        Day run(int minutes, double watts, double speed, Random noise) {
            start(watts);
            for (int m = 0; m < minutes; m++) {
                double now = watts;
                for (int s = 0; s < 6; s++) {
                    now = noise == null ? watts : watts + (noise.nextDouble() - 0.5) * 3000;
                    soc = Math.max(0, Math.min(100, soc + now * speed / 360.0 / 1000 / CAPACITY * 100));
                }
                time = time.plus(Duration.ofMinutes(1));
                sample(now);
            }
            return this;
        }

        /** The SOC moves by itself - what a BMS recalculating it does. */
        Day jump(double points, double watts) {
            start(watts);
            soc += points;
            time = time.plus(Duration.ofMinutes(1));
            sample(watts);
            return this;
        }

        Day gap(Duration length) {
            time = time.plus(length);
            return this;
        }

        private void start(double watts) {
            if (points.isEmpty()) {
                sample(watts);
            }
        }

        private void sample(double watts) {
            points.add(new Point(time, (int) Math.floor(soc), watts, temperature, grid, mode, remote));
        }
    }

    Result check(Day day) {
        return check(day, List.of());
    }

    Result check(Day day, List<Busy> busy) {
        return detector.check(DAY, day.points, busy);
    }

    static List<Anomaly> of(Result result, Kind kind) {
        return result.anomalies().stream().filter(a -> a.kind() == kind).toList();
    }

    // ------------------------------------------------------------------ a healthy battery

    @Test
    void aHealthyChargeAndDischargeAreNotReported() {
        Result result = check(new Day(30).run(120, 3000, 1).run(30, 0, 1).run(150, -1800, 1));

        assertThat(result.anomalies()).isEmpty();
        assertThat(result.chargeCapacity()).isCloseTo(CAPACITY, within(0.6));
        assertThat(result.dischargeCapacity()).isCloseTo(CAPACITY, within(0.6));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 5, 8, 13, 21, 34, 42, 55, 89, 144, 233, 377, 610, 987, 1597, 2584, 4181, 6765})
    void aBusyCloudyDayIsNotReported(int seed) {
        // power changing every 10 s by up to ±1.5 kW, read once a minute - the energy is only roughly
        // known - and a stretch where the battery keeps turning between charging and discharging
        Random noise = new Random(seed);
        Result result = check(new Day(15).run(180, 2500, 1, noise).run(90, 300, 1, noise).run(300, -1200, 1, noise)
                .run(120, 4500, 1, noise));

        assertThat(result.anomalies()).isEmpty();
        // far noisier than a real battery, and the capacity it shows is still within 15 %
        assertThat(result.chargeCapacity()).isCloseTo(CAPACITY, within(CAPACITY * 0.15));
        assertThat(result.dischargeCapacity()).isCloseTo(CAPACITY, within(CAPACITY * 0.15));
    }

    @Test
    void aFullBatteryToppingUpIsNotReported() {
        Result result = check(new Day(94).run(30, 3000, 1).run(120, 400, 0));

        assertThat(result.anomalies()).isEmpty();
    }

    @Test
    void samplesFarApartAreNotCompared() {
        // the application was down for two hours while the battery charged
        Result result = check(new Day(40).run(20, 2000, 1).gap(Duration.ofHours(2)).jump(25, 2000).run(20, 2000, 1));

        assertThat(result.anomalies()).isEmpty();
    }

    // ------------------------------------------------------------------ the SOC against the energy

    @Test
    void aSocJumpingToFullIsReportedOnce() {
        // a cell full early: the BMS puts the charge from 78 to 87 % at once
        Result result = check(new Day(40).run(90, 3000, 1).jump(9, 3000).run(10, 3000, 1));

        List<Anomaly> jumps = of(result, Kind.SOC_JUMP);
        assertThat(jumps).hasSize(1);
        Anomaly jump = jumps.getFirst();
        assertThat(jump.title()).isEqualTo("Nabití baterie poskočilo nahoru");
        assertThat(jump.severity()).isEqualTo(Severity.INFO);
        assertThat(Duration.between(jump.start(), jump.end())).isLessThanOrEqualTo(Duration.ofMinutes(2));
        assertThat(jump.end()).isEqualTo(NOON.plus(Duration.ofMinutes(91)));
        assertThat(jump.detail()).isEqualTo("Nabití 78 → 87 %, do baterie šlo 0,05 kWh, což odpovídá 78 %.");
        // the jump explains the charge being "fast" - it is not reported twice
        assertThat(of(result, Kind.CAPACITY)).isEmpty();
        // ... but it shows in what the day's charge held
        assertThat(result.chargeCapacity()).isLessThan(CAPACITY - 0.5);
    }

    @Test
    void aSocFallingAtTheBottomIsAWarning() {
        Result result = check(new Day(60).run(120, -1500, 1).jump(-12, -1500).run(5, -1500, 1));

        List<Anomaly> jumps = of(result, Kind.SOC_JUMP);
        assertThat(jumps).hasSize(1);
        assertThat(jumps.getFirst().title()).isEqualTo("Nabití baterie spadlo");
        assertThat(jumps.getFirst().severity()).isEqualTo(Severity.WARNING);
    }

    @Test
    void aSocRunningAwayForLongerThanTheWindowIsOneFinding() {
        // a BMS correcting the charge near full takes its time: 20 minutes of the SOC going 2.5x as fast
        Result result = check(new Day(40).run(60, 3000, 1).run(20, 3000, 2.5).run(20, 3000, 1));

        Anomaly jump = of(result, Kind.SOC_JUMP).getFirst();
        assertThat(of(result, Kind.SOC_JUMP)).hasSize(1);
        assertThat(jump.severity()).isEqualTo(Severity.WARNING);
        assertThat(jump.start()).isBetween(NOON.plus(Duration.ofMinutes(57)), NOON.plus(Duration.ofMinutes(62)));
        assertThat(jump.end()).isBetween(NOON.plus(Duration.ofMinutes(78)), NOON.plus(Duration.ofMinutes(82)));
    }

    @Test
    void aSlowDischargeOffByAFewPointsIsNotReported() {
        // 5 hours at 250 W: 1.25 kWh, 10.8 %, and the SOC fell 14
        Result result = check(new Day(36).run(300, -250, 1.3));

        assertThat(result.anomalies()).isEmpty();
    }

        @Test
    void aSocNotMovingWhileTheBatteryChargesIsReported() {
        // 1 kWh an hour goes in, the SOC stays put: the energy goes nowhere the BMS counts
        Result result = check(new Day(55).run(90, 2000, 0.1));

        assertThat(of(result, Kind.SOC_JUMP)).isEmpty();
        List<Anomaly> runs = of(result, Kind.CAPACITY);
        assertThat(runs).hasSize(1);
        assertThat(runs.getFirst().title()).isEqualTo("Nabití roste pomaleji, než odpovídá energii");
        assertThat(runs.getFirst().severity()).isEqualTo(Severity.WARNING);
        assertThat(runs.getFirst().detail())
                .isEqualTo("Do baterie šlo 3,0 kWh, což odpovídá 26 % kapacity, nabití ale stouplo jen o 2 % (55 → 57 %).");
    }

    @Test
    void aBatteryHoldingLessThanItShouldIsReported() {
        // the SOC moves 1.8x as fast as the energy - the battery holds about 6.4 kWh, not 11.6
        Result result = check(new Day(20).run(60, 3000, 1.8).run(60, -2000, 1.8));

        List<Anomaly> runs = of(result, Kind.CAPACITY);
        assertThat(runs).extracting(Anomaly::title).containsExactly(
                "Baterie se nabíjí rychleji, než odpovídá energii", "Baterie se vybíjí rychleji, než odpovídá energii");
        assertThat(runs).allMatch(a -> a.severity() == Severity.WARNING);
        assertThat(of(result, Kind.SOC_JUMP)).isEmpty();
        assertThat(result.chargeCapacity()).isCloseTo(CAPACITY / 1.8, within(0.6));
    }

    @Test
    void aSmallDeviationIsOnlyANotice() {
        Result result = check(new Day(20).run(120, 3000, 1.4));

        assertThat(of(result, Kind.CAPACITY)).singleElement().extracting(Anomaly::severity).isEqualTo(Severity.INFO);
    }

    @Test
    void shortChargesAreNotJudged() {
        // 0.5 kWh is 4 % - one SOC point of rounding would be a quarter of it
        Result result = check(new Day(50).run(10, 3000, 2));

        assertThat(of(result, Kind.CAPACITY)).isEmpty();
        assertThat(result.chargeCapacity()).isNull();
    }

    // ------------------------------------------------------------------ real days

    /** Every sample of a day as the Raspberry Pi recorded it. */
    static List<Point> recorded(String day) throws IOException {
        try (InputStream in = AnomalyDetectorTest.class.getResourceAsStream("/anomaly/" + day + ".csv")) {
            assertThat(in).as(day).isNotNull();
            List<String> lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().skip(1).toList();
            return lines.stream().map(line -> {
                String[] c = line.split(",", -1);
                return new Point(Instant.ofEpochMilli(Long.parseLong(c[0])),
                        c[1].isEmpty() ? null : Integer.valueOf(c[1]),
                        c[2].isEmpty() ? null : Double.valueOf(c[2]),
                        c[3].isEmpty() ? null : Double.valueOf(c[3]),
                        c[4].isEmpty() ? null : Double.valueOf(c[4]),
                        c[5].isEmpty() ? null : WorkMode.valueOf(c[5]),
                        c[6].isEmpty() ? null : "1".equals(c[6]));
            }).toList();
        }
    }

    static String local(Instant instant) {
        return instant.atZone(ZONE).toLocalTime().toString();
    }

    @Test
    void theNightOfFourteenthDecemberIsOneJumpToFull() throws IOException {
        // grid charging at 2.9 kW: from 83 % the BMS cut the current, yet the SOC raced to 100 %
        Result result = detector.check(LocalDate.of(2026, 12, 14), recorded("2026-12-14"), List.of());

        assertThat(result.anomalies()).singleElement().satisfies(jump -> {
            assertThat(jump.kind()).isEqualTo(Kind.SOC_JUMP);
            assertThat(jump.severity()).isEqualTo(Severity.WARNING);
            assertThat(local(jump.start())).isBetween("03:16", "03:20");
            assertThat(local(jump.end())).isBetween("03:36", "03:39");
            assertThat(jump.detail()).matches("Nabití 8\\d → (99|100) %, do baterie šlo 0,\\d+ kWh, což odpovídá 8\\d %\\.");
        });
        assertThat(result.chargeCapacity()).isBetween(10.0, 11.6);
    }

    @Test
    void theSlowAfternoonOfFifteenthDecemberIsFine() throws IOException {
        Result result = detector.check(LocalDate.of(2026, 12, 15), recorded("2026-12-15"), List.of());

        assertThat(result.anomalies()).isEmpty();
    }

    // ------------------------------------------------------------------ an idle battery

    @Test
    void aBatteryNotChargingWhileTheSurplusIsExportedIsReported() {
        List<Anomaly> idle = of(check(new Day(60).grid(1800).run(40, 0, 1)), Kind.CHARGE_IDLE);
        assertThat(idle).hasSize(1);
        assertThat(idle.getFirst().severity()).isEqualTo(Severity.INFO);
        assertThat(idle.getFirst().detail())
                .isEqualTo("40 min v režimu Vlastní spotřeba šlo do sítě průměrně 1,8 kW, baterie při 60 % nenabíjela.");
    }

    @Test
    void aLongIdleBatteryIsAWarningAndAColdOneIsSaidSo() {
        Anomaly idle = of(check(new Day(60).grid(1000).temperature(3).run(70, 0, 1)), Kind.CHARGE_IDLE).getFirst();
        assertThat(idle.severity()).isEqualTo(Severity.WARNING);
        assertThat(idle.detail()).endsWith("Baterie měla jen 3 °C, chladná baterie bere a dává méně proudu.");
    }

    @Test
    void anIdleBatteryIsNormalWhenFullUnderRemoteControlOrInAnotherMode() {
        assertThat(check(new Day(96).grid(2000).run(60, 0, 1)).anomalies()).isEmpty();
        assertThat(check(new Day(60).grid(2000).run(60, 0, 1),
                List.of(new Busy(NOON.minusSeconds(60), NOON.plus(Duration.ofHours(2))))).anomalies()).isEmpty();
        assertThat(check(new Day(60).grid(2000).remote().run(60, 0, 1)).anomalies()).isEmpty();
        assertThat(check(new Day(60).grid(2000).mode(WorkMode.FEED_IN_PRIORITY).run(60, 0, 1)).anomalies()).isEmpty();
        // ... but not in self-use, below full, with nothing else running
        assertThat(check(new Day(60).grid(2000).run(60, 0, 1)).anomalies()).isNotEmpty();
    }

    @Test
    void aBatteryNotDischargingWhileTheHouseImportsIsReportedAboveTheReserve() {
        assertThat(of(check(new Day(55).grid(-900).run(30, 0, 1)), Kind.DISCHARGE_IDLE)).singleElement()
                .extracting(Anomaly::title).isEqualTo("Baterie nevybíjela, dům bral ze sítě");

        // the real evening of 4 December: the inverter keeps 20 % for itself
        assertThat(check(new Day(20).grid(-900).run(180, 0, 1)).anomalies()).isEmpty();
    }

    // ------------------------------------------------------------------ temperature

    @Test
    void aHotBatteryIsReportedButNotOneOddReading() {
        Day day = new Day(50).run(5, 0, 1).temperature(47).run(1, 0, 1).temperature(25).run(30, 0, 1);
        assertThat(check(day).anomalies()).isEmpty();

        day.temperature(47.5).run(10, 0, 1);
        assertThat(of(check(day), Kind.TEMPERATURE)).singleElement().satisfies(a -> {
            assertThat(a.title()).isEqualTo("Baterie byla přehřátá");
            assertThat(a.detail()).isEqualTo("Až 47,5 °C, mez je 45 °C.");
        });
    }
}
