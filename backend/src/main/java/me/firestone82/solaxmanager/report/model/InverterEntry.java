package me.firestone82.solaxmanager.report.model;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Energy of a 5 minute interval of the SolaX portal export, in MWh, stamped with the END of the
 * interval.
 */
public record InverterEntry(LocalDateTime dateTime, double yieldMWh, double exportMWh, double consumptionMWh, double importMWh) {

    public InverterEntry minus(InverterEntry other) {
        return new InverterEntry(dateTime, yieldMWh - other.yieldMWh, exportMWh - other.exportMWh,
                consumptionMWh - other.consumptionMWh, importMWh - other.importMWh);
    }

    /** Sums per quarter, keyed by the quarter START. */
    public static Map<LocalDateTime, InverterEntry> quarterHourly(List<InverterEntry> data) {
        return data.stream()
                .collect(Collectors.groupingBy(e -> Quarters.start(e.dateTime().minusMinutes(5))))
                .entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> new InverterEntry(
                        entry.getKey(),
                        entry.getValue().stream().mapToDouble(InverterEntry::yieldMWh).sum(),
                        entry.getValue().stream().mapToDouble(InverterEntry::exportMWh).sum(),
                        entry.getValue().stream().mapToDouble(InverterEntry::consumptionMWh).sum(),
                        entry.getValue().stream().mapToDouble(InverterEntry::importMWh).sum())));
    }
}
