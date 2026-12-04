package me.firestone82.solaxmanager.season;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class SeasonServiceTest {

    private final SeasonService service = new SeasonService(new SeasonProperties("04-01", "09-30"),
            Clock.system(ZoneId.of("Europe/Prague")));

    @Test
    void summerBoundsAreInclusive() {
        assertThat(service.seasonOf(LocalDate.of(2026, 3, 31))).isEqualTo(Season.WINTER);
        assertThat(service.seasonOf(LocalDate.of(2026, 4, 1))).isEqualTo(Season.SUMMER);
        assertThat(service.seasonOf(LocalDate.of(2026, 9, 30))).isEqualTo(Season.SUMMER);
        assertThat(service.seasonOf(LocalDate.of(2026, 10, 1))).isEqualTo(Season.WINTER);
    }

    @Test
    void rangeMayWrapTheNewYear() {
        SeasonService wrapped = new SeasonService(new SeasonProperties("11-01", "02-28"), Clock.systemUTC());
        assertThat(wrapped.seasonOf(LocalDate.of(2026, 12, 24))).isEqualTo(Season.SUMMER);
        assertThat(wrapped.seasonOf(LocalDate.of(2026, 1, 15))).isEqualTo(Season.SUMMER);
        assertThat(wrapped.seasonOf(LocalDate.of(2026, 6, 1))).isEqualTo(Season.WINTER);
    }

    @Test
    void weekendsAndPublicHolidaysAreDaysOff() {
        assertThat(service.isDayOff(LocalDate.of(2026, 12, 5))).isTrue();   // Saturday
        assertThat(service.isDayOff(LocalDate.of(2026, 12, 2))).isFalse();  // Wednesday
        assertThat(service.isDayOff(LocalDate.of(2026, 10, 28))).isTrue();  // Wednesday, state holiday
        assertThat(service.isDayOff(LocalDate.of(2026, 4, 3))).isTrue();    // Good Friday 2026
        assertThat(service.isDayOff(LocalDate.of(2026, 4, 6))).isTrue();    // Easter Monday 2026
    }

    @Test
    void easterIsComputedCorrectly() {
        assertThat(CzechHolidays.easterSunday(2025)).isEqualTo(LocalDate.of(2025, 4, 20));
        assertThat(CzechHolidays.easterSunday(2026)).isEqualTo(LocalDate.of(2026, 4, 5));
        assertThat(CzechHolidays.easterSunday(2027)).isEqualTo(LocalDate.of(2027, 3, 28));
    }
}
