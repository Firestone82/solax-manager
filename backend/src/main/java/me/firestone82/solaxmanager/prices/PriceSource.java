package me.firestone82.solaxmanager.prices;

import java.util.List;
import java.util.Optional;

/** Where the day-ahead prices come from. */
public interface PriceSource {

    /**
     * @param hour     local hour of the interval start
     * @param minute   local minute of the interval start
     * @param czkPerMwh price, CZK/MWh
     */
    record RawSlot(int hour, int minute, double czkPerMwh, Double eurPerMwh, String level) {
    }

    /** Today's intervals and tomorrow's (empty until published, around 13:00). */
    record RawPrices(List<RawSlot> today, List<RawSlot> tomorrow) {
    }

    Optional<RawPrices> fetch();
}
