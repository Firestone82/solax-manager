package me.firestone82.solaxmanager.season;

import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.format.DateTimeFormatter;

/**
 * Answers the two calendar questions the automation asks: is it summer or winter, and is
 * today a day off (weekend or public holiday), when the house consumes more.
 */
@Service
public class SeasonService {

    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("MM-dd");

    private final Clock clock;
    private final MonthDay summerFrom;
    private final MonthDay summerTo;

    public SeasonService(SeasonProperties properties, Clock clock) {
        this.clock = clock;
        this.summerFrom = MonthDay.parse(properties.summerFrom(), MONTH_DAY);
        this.summerTo = MonthDay.parse(properties.summerTo(), MONTH_DAY);
    }

    public Season current() {
        return seasonOf(LocalDate.now(clock));
    }

    public Season seasonOf(LocalDate date) {
        MonthDay day = MonthDay.from(date);

        boolean summer = summerFrom.isAfter(summerTo)
                // wraps the new year, e.g. 10-01 .. 03-31
                ? !day.isBefore(summerFrom) || !day.isAfter(summerTo)
                : !day.isBefore(summerFrom) && !day.isAfter(summerTo);

        return summer ? Season.SUMMER : Season.WINTER;
    }

    /** Saturday, Sunday or a Czech public holiday. */
    public boolean isDayOff(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        return dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY || CzechHolidays.isHoliday(date);
    }

    public String summerRange() {
        return MONTH_DAY.format(summerFrom) + " – " + MONTH_DAY.format(summerTo);
    }
}
