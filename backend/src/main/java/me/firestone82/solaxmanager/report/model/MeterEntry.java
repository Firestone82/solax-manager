package me.firestone82.solaxmanager.report.model;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * A row of the ČEZ meter export. ČEZ stamps the END of each quarter and gives the average
 * power over it in kW (the column names are kept from the old cache files).
 */
public record MeterEntry(LocalDateTime dateTime, double importMWh, double exportMWh) {

    /**
     * Energy per quarter in kWh, keyed by the quarter START. Values are summed, so both copies
     * of the repeated quarters on the autumn DST day count.
     */
    public static Map<LocalDateTime, MeterEntry> quarterHourly(List<MeterEntry> data) {
        return data.stream()
                .collect(Collectors.groupingBy(e -> Quarters.start(e.dateTime().minusMinutes(15))))
                .entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> new MeterEntry(
                        entry.getKey(),
                        entry.getValue().stream().mapToDouble(MeterEntry::importMWh).sum() / 4.0,
                        entry.getValue().stream().mapToDouble(MeterEntry::exportMWh).sum() / 4.0)));
    }
}
