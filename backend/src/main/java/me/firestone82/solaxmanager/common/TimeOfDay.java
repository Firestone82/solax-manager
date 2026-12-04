package me.firestone82.solaxmanager.common;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;

/**
 * A time of day in minutes, which unlike {@link LocalTime} can also be {@code 24:00} - the end
 * of the day, needed for windows such as "16:00 - 24:00".
 */
public record TimeOfDay(int minutes) implements Comparable<TimeOfDay> {

    public static final TimeOfDay START_OF_DAY = new TimeOfDay(0);
    public static final TimeOfDay END_OF_DAY = new TimeOfDay(24 * 60);

    public TimeOfDay {
        if (minutes < 0 || minutes > 24 * 60) {
            throw new IllegalArgumentException("Time of day out of range: " + minutes + " min");
        }
    }

    /** Parses {@code HH:mm}; {@code 24:00} is the end of the day. */
    public static TimeOfDay of(String text) {
        String[] parts = text.trim().split(":");
        if (parts.length != 2) {
            throw new IllegalArgumentException("Expected HH:mm, got '" + text + "'");
        }

        int hour = Integer.parseInt(parts[0]);
        int minute = Integer.parseInt(parts[1]);

        if (minute < 0 || minute > 59 || hour < 0 || hour > 24 || (hour == 24 && minute != 0)) {
            throw new IllegalArgumentException("Invalid time of day '" + text + "'");
        }

        return new TimeOfDay(hour * 60 + minute);
    }

    public static TimeOfDay ofHour(int hour) {
        return new TimeOfDay(hour * 60);
    }

    public static TimeOfDay of(LocalTime time) {
        return new TimeOfDay(time.getHour() * 60 + time.getMinute());
    }

    public boolean isEndOfDay() {
        return minutes == 24 * 60;
    }

    public int hour() {
        return minutes / 60;
    }

    public int minute() {
        return minutes % 60;
    }

    /** This time on the given day; {@code 24:00} is midnight at the start of the next day. */
    public ZonedDateTime on(LocalDate date, ZoneId zone) {
        if (isEndOfDay()) {
            return date.plusDays(1).atStartOfDay(zone);
        }

        return ZonedDateTime.of(date, LocalTime.of(hour(), minute()), zone);
    }

    @Override
    public int compareTo(TimeOfDay other) {
        return Integer.compare(minutes, other.minutes);
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "%02d:%02d", hour(), minute());
    }
}
