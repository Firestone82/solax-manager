package me.firestone82.solaxmanager.stats;

import me.firestone82.solaxmanager.inverter.model.WorkMode;
import me.firestone82.solaxmanager.stats.Anomaly.Kind;
import me.firestone82.solaxmanager.stats.Anomaly.Severity;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static me.firestone82.solaxmanager.common.Numbers.fmt;
import static me.firestone82.solaxmanager.common.Numbers.fmt1;

/**
 * Looks through one day's samples for a battery that does not behave like one.
 * <p>
 * Most checks rest on one fact: the energy that goes in or out of the battery (its power over
 * time) is worth a known number of SOC points - 1.16 kWh is 10 % of an 11.6 kWh battery. A
 * battery whose cells are out of balance gives itself away by its SOC not following that
 * energy: when one cell reaches full or empty before the others, the BMS recalculates the
 * charge and the SOC jumps near the top or the bottom, and a charge or discharge seems to
 * hold less than it should.
 * <ul>
 *   <li><b>SOC jump</b> - within {@code soc-jump.window} the SOC moved {@code soc-jump.points}
 *       further than the energy explains (a SOC lagging behind the energy is left to the next
 *       check, which sees a whole charge and is not fooled by a reading a few minutes late).</li>
 *   <li><b>Capacity</b> - a whole charge or discharge worth at least {@code capacity.min-points}
 *       moved the SOC more or less than its energy should, by more than {@code capacity.tolerance}.
 *       The capacity the day's charges and discharges imply is returned too: drifting away from the
 *       nominal one over weeks shows a battery losing capacity or balance before any single charge
 *       is far enough off to be reported.</li>
 *   <li><b>Idle</b> - in self-use, with no remote control running, the battery stood still while
 *       the surplus went to the grid below {@code idle.charge-below} %, or while the house drew
 *       from the grid above {@code idle.discharge-above} %: the BMS not letting current through.</li>
 *   <li><b>Temperature</b> - outside the configured range.</li>
 * </ul>
 */
public class AnomalyDetector {

    /** A charge is followed only until the SOC gets here: then it tops up and balances without moving. */
    static final int FULL = 99;

    /** Interruptions this short do not end an idle battery or a temperature out of range. */
    static final Duration GRACE = Duration.ofMinutes(5);

    /** Below this the battery counts as cold, which limits its current - said with an idle battery. */
    private static final double COLD = 10;

    private static final DateTimeFormatter HOURS = DateTimeFormatter.ofPattern("HH:mm");

    /** What the checks need of one sample; {@code null} where the inverter did not report it. */
    public record Point(Instant ts, Integer soc, Double battery, Double temperature, Double grid, WorkMode workMode,
                        Boolean remote) {
    }

    /** A time the inverter was under remote control: selling, charging, a mode window. */
    public record Busy(Instant from, Instant to) {

        boolean contains(Instant ts) {
            return !ts.isBefore(from) && ts.isBefore(to);
        }
    }

    /**
     * @param chargeCapacity    kWh per 100 % the day's charging implied; {@code null} when it moved the SOC too little
     * @param dischargeCapacity the same for discharging
     */
    public record Result(List<Anomaly> anomalies, Double chargeCapacity, Double dischargeCapacity) {
    }

    private final AnomalyProperties properties;
    private final DateTimeFormatter hours;

    public AnomalyDetector(AnomalyProperties properties, ZoneId zone) {
        this.properties = properties;
        this.hours = HOURS.withZone(zone);
    }

    public Result check(LocalDate day, List<Point> samples, List<Busy> busy) {
        List<Point> sorted = samples.stream().sorted(Comparator.comparing(Point::ts)).toList();

        List<Anomaly> jumps = new ArrayList<>();
        List<Anomaly> runs = new ArrayList<>();
        Totals charge = new Totals();
        Totals discharge = new Totals();
        List<List<Point>> segments = segments(sorted);
        for (List<Point> segment : segments) {
            jumps.addAll(jumps(day, segment, steps(segment)));
        }
        for (List<Point> segment : segments) {
            runs(day, segment, steps(segment), jumps, runs, charge, discharge);
        }

        List<Anomaly> found = new ArrayList<>(jumps);
        found.addAll(runs);
        found.addAll(idleBattery(day, sorted, busy, true));
        found.addAll(idleBattery(day, sorted, busy, false));
        found.addAll(temperatures(day, sorted, true));
        found.addAll(temperatures(day, sorted, false));
        found.sort(Comparator.comparing(Anomaly::start));

        double enough = 2.0 * properties.capacity().minPoints();
        return new Result(List.copyOf(found), charge.capacity(enough), discharge.capacity(enough));
    }

    // ------------------------------------------------------------------ energy against the SOC

    /** Samples with a SOC and a battery power, split where they are too far apart to compare. */
    private List<List<Point>> segments(List<Point> sorted) {
        List<List<Point>> segments = new ArrayList<>();
        List<Point> current = new ArrayList<>();
        for (Point p : sorted) {
            if (p.soc() == null || p.battery() == null) {
                continue;
            }
            if (!current.isEmpty() && Duration.between(current.getLast().ts(), p.ts()).compareTo(properties.maxGap()) > 0) {
                segments.add(current);
                current = new ArrayList<>();
            }
            current.add(p);
        }
        segments.add(current);
        segments.removeIf(segment -> segment.size() < 2);
        return segments;
    }

    /** {@code step[k]}: the SOC points the battery's energy from sample k-1 to k is worth. */
    private double[] steps(List<Point> s) {
        double[] step = new double[s.size()];
        for (int k = 1; k < s.size(); k++) {
            step[k] = kwh(s.get(k - 1), s.get(k)) / properties.batteryCapacity() * 100;
        }
        return step;
    }

    /** Energy into (positive) or out of the battery between two samples, kWh. */
    private static double kwh(Point a, Point b) {
        double hours = Duration.between(a.ts(), b.ts()).toMillis() / 3_600_000.0;
        return (a.battery() + b.battery()) / 2 * hours / 1000;
    }

    /**
     * How the SOC moved from sample {@code from} to {@code to}, against what the energy says. The
     * expected SOC stops at 0 and 100: a full battery taking a little more is no jump.
     */
    private record Window(int from, int to, int socFrom, int socTo, double expected, double kwh) {

        int actual() {
            return socTo - socFrom;
        }

        double unexplained() {
            return actual() - expected;
        }

        /** The SOC went further than the energy, not just lagged behind it. */
        boolean isJump(int points) {
            return Math.abs(unexplained()) >= points && actual() != 0 && Math.signum(unexplained()) == Math.signum(actual());
        }
    }

    private Window window(List<Point> s, double[] step, int from, int to) {
        int start = s.get(from).soc();
        double model = start;
        double kwh = 0;
        for (int k = from + 1; k <= to; k++) {
            model = Math.max(0, Math.min(100, model + step[k]));
            kwh += step[k] * properties.batteryCapacity() / 100;
        }
        return new Window(from, to, start, s.get(to).soc(), model - start, kwh);
    }

    private List<Anomaly> jumps(LocalDate day, List<Point> s, double[] step) {
        int points = properties.socJump().points();
        Duration length = properties.socJump().window();
        List<Anomaly> found = new ArrayList<>();

        Window best = null;
        // a reported jump stays inside the sliding window for a while - it must not be reported again
        Instant reportedUntil = null;
        double reportedSign = 0;

        int j = 0;
        for (int i = 1; i < s.size(); i++) {
            while (Duration.between(s.get(j).ts(), s.get(i).ts()).compareTo(length) > 0) {
                j++;
            }
            Window w = j < i ? window(s, step, j, i) : null;
            boolean jump = w != null && w.isJump(points)
                    && !(reportedUntil != null && Math.signum(w.unexplained()) == reportedSign
                    && s.get(j).ts().isBefore(reportedUntil));

            if (jump && (best == null || Math.signum(w.unexplained()) == Math.signum(best.unexplained()))) {
                // the first window that holds the whole jump; later ones hold it too, with noise
                if (best == null || Math.abs(w.unexplained()) > Math.abs(best.unexplained()) + 0.5) {
                    best = w;
                }
                continue;
            }
            if (best != null) {
                Window tight = tighten(s, step, best);
                found.add(jump(day, s, tight));
                reportedUntil = s.get(tight.to()).ts();
                reportedSign = Math.signum(tight.unexplained());
                best = jump ? w : null;
            }
        }
        if (best != null) {
            found.add(jump(day, s, tighten(s, step, best)));
        }
        return found;
    }

    /** The shortest window that still holds (nearly) the whole jump - when it happened. */
    private Window tighten(List<Point> s, double[] step, Window w) {
        Window tight = w;
        for (int from = w.from() + 1; from < w.to(); from++) {
            Window shorter = window(s, step, from, w.to());
            if (Math.signum(shorter.unexplained()) != Math.signum(w.unexplained())
                    || Math.abs(shorter.unexplained()) < Math.abs(w.unexplained()) - 1) {
                break;
            }
            tight = shorter;
        }
        return tight;
    }

    private Anomaly jump(LocalDate day, List<Point> s, Window w) {
        double unexplained = Math.abs(w.unexplained());
        Severity severity = unexplained >= 2.0 * properties.socJump().points() ? Severity.WARNING : Severity.INFO;
        String title = w.unexplained() > 0 ? "Nabití baterie poskočilo nahoru" : "Nabití baterie spadlo";
        String detail = "%s: nabití %d → %d %%, %s, což odpovídá %d %%.".formatted(
                span(s.get(w.from()).ts(), s.get(w.to()).ts()), w.socFrom(), w.socTo(), flow(w.kwh()),
                Math.round(w.socFrom() + w.expected()));
        return new Anomaly(day, Kind.SOC_JUMP, severity, s.get(w.from()).ts(), s.get(w.to()).ts(), title, detail);
    }

    /**
     * Splits the samples into charges and discharges and judges each. A run lasts from the first
     * step the battery is charging (or discharging) to the last, idle stretches included, until
     * it turns the other way.
     */
    private void runs(LocalDate day, List<Point> s, double[] step, List<Anomaly> jumps, List<Anomaly> found,
                      Totals charge, Totals discharge) {
        int idle = properties.idle().batteryPower();
        int direction = 0;
        int start = -1;
        int last = -1;
        for (int k = 1; k < s.size(); k++) {
            int d = direction(s.get(k - 1), s.get(k), idle);
            if (d == 0) {
                continue;
            }
            if (d != direction) {
                if (direction != 0) {
                    judge(day, s, step, start, last, direction, jumps, found, direction > 0 ? charge : discharge);
                }
                direction = d;
                start = k - 1;
            }
            last = k;
        }
        if (direction != 0) {
            judge(day, s, step, start, last, direction, jumps, found, direction > 0 ? charge : discharge);
        }
    }

    private static int direction(Point a, Point b, int idle) {
        if (a.battery() >= idle && b.battery() >= idle) {
            return 1;
        }
        if (a.battery() <= -idle && b.battery() <= -idle) {
            return -1;
        }
        return 0;
    }

    private void judge(LocalDate day, List<Point> s, double[] step, int from, int to, int direction,
                       List<Anomaly> jumps, List<Anomaly> found, Totals totals) {
        if (direction > 0) {
            if (s.get(from).soc() >= FULL) {
                return;
            }
            for (int k = from + 1; k <= to; k++) {
                if (s.get(k).soc() >= FULL) {
                    to = k;
                    break;
                }
            }
        }
        Window w = window(s, step, from, to);
        double energy = w.kwh() / properties.batteryCapacity() * 100;
        int minPoints = properties.capacity().minPoints();
        if (Math.abs(energy) < minPoints / 2.0) {
            return;
        }
        // a jump inside belongs to the capacity the day shows - a battery out of balance holds less
        totals.add(Math.abs(w.kwh()), w.actual() * direction);

        Instant start = s.get(from).ts();
        Instant end = s.get(to).ts();
        boolean jumped = jumps.stream().anyMatch(j -> j.start().isBefore(end) && j.end().isAfter(start));
        double off = w.actual() - energy;
        double tolerance = properties.capacity().tolerance() * Math.abs(energy);
        if (jumped || Math.abs(energy) < minPoints || Math.abs(off) < tolerance) {
            return;
        }

        boolean faster = Math.abs(w.actual()) > Math.abs(energy) && Math.signum(w.actual()) == direction;
        String title = direction > 0
                ? faster ? "Baterie se nabíjí rychleji, než odpovídá energii" : "Nabití roste pomaleji, než odpovídá energii"
                : faster ? "Baterie se vybíjí rychleji, než odpovídá energii" : "Nabití klesá pomaleji, než odpovídá energii";
        String moved = w.actual() == 0 ? "se nezměnilo"
                : (w.actual() > 0 ? "stouplo " : "kleslo ") + (faster || Math.signum(w.actual()) != direction ? "o " : "jen o ")
                + Math.abs(w.actual()) + " %";
        String detail = "%s: %s, což odpovídá %d %% kapacity, nabití ale %s (%d → %d %%).".formatted(
                span(start, end), flow(w.kwh()), Math.round(Math.abs(energy)), moved, w.socFrom(), w.socTo());
        Severity severity = Math.abs(off) >= 2 * tolerance ? Severity.WARNING : Severity.INFO;
        found.add(new Anomaly(day, Kind.CAPACITY, severity, start, end, title, detail));
    }

    /** Energy and SOC points of the day's charges (or discharges). */
    private static final class Totals {
        private double kwh;
        private double points;

        void add(double kwh, double points) {
            this.kwh += kwh;
            this.points += points;
        }

        /** kWh per 100 %, once the SOC has moved enough points to tell. */
        Double capacity(double enough) {
            return points >= enough ? kwh / points * 100 : null;
        }
    }

    // ------------------------------------------------------------------ an idle battery

    private List<Anomaly> idleBattery(LocalDate day, List<Point> sorted, List<Busy> busy, boolean charging) {
        List<Anomaly> found = new ArrayList<>();
        Episode episode = null;
        for (Point p : sorted) {
            if (!isIdle(p, busy, charging)) {
                continue;
            }
            if (episode != null && Duration.between(episode.last, p.ts()).compareTo(GRACE) > 0) {
                idleAnomaly(day, episode, charging).ifPresent(found::add);
                episode = null;
            }
            if (episode == null) {
                episode = new Episode(p.ts());
            }
            episode.add(p);
        }
        if (episode != null) {
            idleAnomaly(day, episode, charging).ifPresent(found::add);
        }
        return found;
    }

    private boolean isIdle(Point p, List<Busy> busy, boolean charging) {
        AnomalyProperties.Idle idle = properties.idle();
        if (p.workMode() != WorkMode.SELF_USE || Boolean.TRUE.equals(p.remote())
                || p.soc() == null || p.battery() == null || p.grid() == null
                || Math.abs(p.battery()) >= idle.batteryPower()
                || busy.stream().anyMatch(b -> b.contains(p.ts()))) {
            return false;
        }
        return charging
                ? p.grid() >= idle.gridPower() && p.soc() < idle.chargeBelow()
                : -p.grid() >= idle.gridPower() && p.soc() > idle.dischargeAbove();
    }

    private Optional<Anomaly> idleAnomaly(LocalDate day, Episode e, boolean charging) {
        Duration least = properties.idle().duration();
        if (e.length().compareTo(least) < 0) {
            return Optional.empty();
        }
        Severity severity = e.length().compareTo(least.multipliedBy(3)) >= 0 ? Severity.WARNING : Severity.INFO;
        String soc = e.socMin == e.socMax ? e.socMin + " %" : e.socMin + "–" + e.socMax + " %";
        String cold = e.temperatureMin != null && e.temperatureMin <= COLD
                ? " Baterie měla jen %s °C, chladná baterie bere a dává méně proudu.".formatted(degrees(e.temperatureMin))
                : "";
        String title = charging ? "Baterie nenabíjela, přebytek šel do sítě" : "Baterie nevybíjela, dům bral ze sítě";
        String detail = "%s (%d min): v režimu %s %s průměrně %s kW, baterie při %s %s.%s".formatted(
                span(e.start, e.last), e.length().toMinutes(), WorkMode.SELF_USE.label(),
                charging ? "šlo do sítě" : "šlo ze sítě", fmt1(Math.abs(e.gridSum / e.count) / 1000), soc,
                charging ? "nenabíjela" : "nevybíjela", cold);
        Kind kind = charging ? Kind.CHARGE_IDLE : Kind.DISCHARGE_IDLE;
        return Optional.of(new Anomaly(day, kind, severity, e.start, e.last, title, detail));
    }

    // ------------------------------------------------------------------ temperature

    private List<Anomaly> temperatures(LocalDate day, List<Point> sorted, boolean hot) {
        AnomalyProperties.Temperature limits = properties.temperature();
        List<Anomaly> found = new ArrayList<>();
        Episode episode = null;
        for (Point p : sorted) {
            Double t = p.temperature();
            if (t == null || (hot ? t <= limits.max() : t >= limits.min())) {
                continue;
            }
            if (episode != null && Duration.between(episode.last, p.ts()).compareTo(GRACE) > 0) {
                temperatureAnomaly(day, episode, hot).ifPresent(found::add);
                episode = null;
            }
            if (episode == null) {
                episode = new Episode(p.ts());
            }
            episode.add(p);
        }
        if (episode != null) {
            temperatureAnomaly(day, episode, hot).ifPresent(found::add);
        }
        return found;
    }

    private Optional<Anomaly> temperatureAnomaly(LocalDate day, Episode e, boolean hot) {
        // one odd reading is not a battery out of range
        if (e.count < 2) {
            return Optional.empty();
        }
        AnomalyProperties.Temperature limits = properties.temperature();
        String detail = "%s: %s %s °C, mez je %s °C.".formatted(span(e.start, e.last), hot ? "až" : "jen",
                degrees(hot ? e.temperatureMax : e.temperatureMin), degrees(hot ? limits.max() : limits.min()));
        return Optional.of(new Anomaly(day, Kind.TEMPERATURE, Severity.WARNING, e.start, e.last,
                hot ? "Baterie byla přehřátá" : "Baterie byla podchlazená", detail));
    }

    /** Consecutive samples of one kind of trouble. */
    private static final class Episode {
        final Instant start;
        Instant last;
        int count;
        double gridSum;
        int socMin = Integer.MAX_VALUE;
        int socMax = Integer.MIN_VALUE;
        Double temperatureMin;
        Double temperatureMax;

        Episode(Instant start) {
            this.start = start;
            this.last = start;
        }

        void add(Point p) {
            last = p.ts();
            count++;
            if (p.grid() != null) {
                gridSum += p.grid();
            }
            if (p.soc() != null) {
                socMin = Math.min(socMin, p.soc());
                socMax = Math.max(socMax, p.soc());
            }
            if (p.temperature() != null) {
                temperatureMin = temperatureMin == null ? p.temperature() : Math.min(temperatureMin, p.temperature());
                temperatureMax = temperatureMax == null ? p.temperature() : Math.max(temperatureMax, p.temperature());
            }
        }

        Duration length() {
            return Duration.between(start, last);
        }
    }

    // ------------------------------------------------------------------ text

    private String span(Instant from, Instant to) {
        return hours.format(from) + "–" + hours.format(to);
    }

    private static String degrees(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : fmt1(value);
    }

    private static String flow(double kwh) {
        if (Math.abs(kwh) < 0.01) {
            return "baterie stála";
        }
        String amount = Math.abs(kwh) < 1 ? fmt(Math.abs(kwh)) : fmt1(Math.abs(kwh));
        return (kwh > 0 ? "do baterie šlo " : "z baterie šlo ") + amount + " kWh";
    }
}
