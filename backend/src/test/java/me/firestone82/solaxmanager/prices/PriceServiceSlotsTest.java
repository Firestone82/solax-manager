package me.firestone82.solaxmanager.prices;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PriceServiceSlotsTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Prague");

    private static List<PriceSource.RawSlot> raw(int count) {
        List<PriceSource.RawSlot> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(new PriceSource.RawSlot((i / 4) % 24, (i % 4) * 15, 1000 + i, null, "medium"));
        }
        return list;
    }

    @Test
    void ordinaryDayHas96ConsecutiveSlots() {
        List<PriceSlot> slots = PriceService.toSlots(LocalDate.of(2026, 12, 2), raw(96), ZONE);
        assertThat(slots).hasSize(96);
        assertThat(slots.getFirst().start()).isEqualTo(LocalDate.of(2026, 12, 2).atStartOfDay(ZONE).toInstant());
        assertThat(slots.getLast().end()).isEqualTo(LocalDate.of(2026, 12, 3).atStartOfDay(ZONE).toInstant());
        assertThat(slots.getFirst().price()).isEqualTo(1.0);
    }

    @Test
    void springForwardDayHas92Slots() {
        LocalDate day = LocalDate.of(2026, 3, 29);
        List<PriceSlot> slots = PriceService.toSlots(day, raw(92), ZONE);
        assertThat(slots).hasSize(92);
        assertThat(slots.getLast().end()).isEqualTo(day.plusDays(1).atStartOfDay(ZONE).toInstant());
        for (int i = 1; i < slots.size(); i++) {
            assertThat(slots.get(i).start()).isEqualTo(slots.get(i - 1).end());
        }
    }

    @Test
    void fallBackDayHas100Slots() {
        LocalDate day = LocalDate.of(2026, 10, 25);
        List<PriceSlot> slots = PriceService.toSlots(day, raw(100), ZONE);
        assertThat(slots).hasSize(100);
        assertThat(Duration.between(slots.getFirst().start(), slots.getLast().end())).isEqualTo(Duration.ofHours(25));
    }

    @Test
    void unexpectedCountFallsBackToWallClockTimes() {
        // 96 entries on a 92-slot day: placed by local time, the missing hour collapses
        LocalDate day = LocalDate.of(2026, 3, 29);
        List<PriceSlot> slots = PriceService.toSlots(day, raw(96), ZONE);
        assertThat(slots.size()).isLessThanOrEqualTo(96);
        assertThat(slots).isSortedAccordingTo((a, b) -> a.start().compareTo(b.start()));
    }
}
