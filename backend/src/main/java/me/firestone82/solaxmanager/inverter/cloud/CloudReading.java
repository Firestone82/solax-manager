package me.firestone82.solaxmanager.inverter.cloud;

import me.firestone82.solaxmanager.inverter.model.WorkMode;

import java.time.Instant;

/**
 * What the cloud reports about the installation, already unit-normalised (W, kWh, %).
 * Any field may be {@code null}.
 */
public record CloudReading(
        Instant reportedAt,
        String inverterSn,
        Integer deviceStatus,
        WorkMode workMode,
        Boolean remoteControl,
        Double inverterPower,
        Double inverterTemperature,
        Double pvPower,
        Double gridPower,
        Double loadPower,
        Double dailyYield,
        Double dailyExport,
        Double dailyImport,
        Integer batterySoc,
        Double batterySoh,
        Double batteryPower,
        Double batteryTemperature,
        Double dailyCharged,
        Double dailyDischarged
) {
}
