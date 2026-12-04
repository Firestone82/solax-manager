package me.firestone82.solaxmanager.season;

import java.time.LocalDate;
import java.time.MonthDay;
import java.util.Map;
import java.util.Optional;

/**
 * Public holidays of the Czech Republic (zákon č. 245/2000 Sb.).
 */
public final class CzechHolidays {

    private static final Map<MonthDay, String> FIXED = Map.ofEntries(
            Map.entry(MonthDay.of(1, 1), "Den obnovy samostatného českého státu, Nový rok"),
            Map.entry(MonthDay.of(5, 1), "Svátek práce"),
            Map.entry(MonthDay.of(5, 8), "Den vítězství"),
            Map.entry(MonthDay.of(7, 5), "Den slovanských věrozvěstů Cyrila a Metoděje"),
            Map.entry(MonthDay.of(7, 6), "Den upálení mistra Jana Husa"),
            Map.entry(MonthDay.of(9, 28), "Den české státnosti"),
            Map.entry(MonthDay.of(10, 28), "Den vzniku samostatného československého státu"),
            Map.entry(MonthDay.of(11, 17), "Den boje za svobodu a demokracii"),
            Map.entry(MonthDay.of(12, 24), "Štědrý den"),
            Map.entry(MonthDay.of(12, 25), "1. svátek vánoční"),
            Map.entry(MonthDay.of(12, 26), "2. svátek vánoční")
    );

    private CzechHolidays() {
    }

    public static boolean isHoliday(LocalDate date) {
        return name(date).isPresent();
    }

    public static Optional<String> name(LocalDate date) {
        String fixed = FIXED.get(MonthDay.from(date));
        if (fixed != null) {
            return Optional.of(fixed);
        }

        LocalDate easter = easterSunday(date.getYear());
        if (date.equals(easter.minusDays(2))) {
            return Optional.of("Velký pátek");
        }

        if (date.equals(easter.plusDays(1))) {
            return Optional.of("Velikonoční pondělí");
        }

        return Optional.empty();
    }

    /** Anonymous Gregorian algorithm (Meeus/Jones/Butcher). */
    static LocalDate easterSunday(int year) {
        int a = year % 19;
        int b = year / 100;
        int c = year % 100;
        int d = b / 4;
        int e = b % 4;
        int f = (b + 8) / 25;
        int g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30;
        int i = c / 4;
        int k = c % 4;
        int l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        int month = (h + l - 7 * m + 114) / 31;
        int day = ((h + l - 7 * m + 114) % 31) + 1;
        return LocalDate.of(year, month, day);
    }
}
