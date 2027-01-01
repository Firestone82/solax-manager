package me.firestone82.solaxmanager.stats;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * What the statistics count as odd behaviour of the battery. See {@link AnomalyDetector}.
 *
 * @param batteryCapacity what 100 % of charge is, kWh - SOC points are worked out from the energy with it
 * @param maxGap          samples further apart are not compared: the energy between them is unknown
 */
@ConfigurationProperties("stats.checks")
public record AnomalyProperties(
        boolean enabled,
        double batteryCapacity,
        Duration maxGap,
        SocJump socJump,
        Capacity capacity,
        Idle idle,
        Temperature temperature
) {

    /**
     * @param points the SOC moving this many points further than the battery's energy explains, within
     *               {@code window}; twice as many is a warning
     */
    public record SocJump(int points, Duration window) {
    }

    /**
     * @param tolerance     a charge or discharge whose SOC change is off by more than this share of what
     *                      its energy should give; twice as much is a warning
     * @param minPoints     shorter charges and discharges (worth fewer SOC points) are not judged
     * @param minDifference ... and none is reported off by fewer SOC points than this
     */
    public record Capacity(double tolerance, int minPoints, int minDifference) {
    }

    /**
     * @param batteryPower   the battery counts as idle under this, W
     * @param gridPower      ... while at least this much goes to (could charge) or comes from (could
     *                       discharge) the grid, W
     * @param duration       for at least this long; three times as long is a warning
     * @param chargeBelow    at or above this SOC not charging is normal - the battery is full or balancing
     * @param dischargeAbove at or below this SOC not discharging is normal - keep it above the self-use
     *                       minimum SOC set on the inverter
     */
    public record Idle(int batteryPower, int gridPower, Duration duration, int chargeBelow, int dischargeAbove) {
    }

    /** Battery temperature outside these bounds, degrees Celsius. */
    public record Temperature(double min, double max) {
    }
}
