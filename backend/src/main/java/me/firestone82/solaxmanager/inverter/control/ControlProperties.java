package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.inverter.cloud.SolaxCloud;
import me.firestone82.solaxmanager.inverter.model.Transport;
import me.firestone82.solaxmanager.inverter.model.WorkMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Which transport carries which operation, and how a cloud command is verified.
 *
 * @param workMode             transports for persistent work mode changes, in order of preference
 * @param exportLimit          transports for the export limit
 * @param remoteControl        transports for selling/charging sessions; the Modbus fallback is
 *                             the persistent MANUAL mode, ended by the application
 * @param verifyTimeout        how long a cloud command may take to show up over Modbus
 * @param verifyInterval       how often it is looked for in the meantime
 * @param snapshotCache        how long one combined reading is reused
 * @param attributionWindow    a mode reported this long after this application wrote it is its own
 * @param watchInterval        how often the work mode is read back for changes made elsewhere
 * @param sessionGuardInterval how often running remote control sessions are checked
 * @param remoteModes          how each work mode is emulated for a time window; PERSISTENT
 *                             writes the work mode and restores it when the window ends
 * @param verifyModeWindows    confirm a cloud mode window over Modbus before trusting it - off by
 *                             default, the X3 G4 firmware does not reliably report modes 5-7 in
 *                             its ModbusPowerControl register
 * @param maxWindow            longest window sent in one command (the cloud takes 16 bit seconds)
 * @param deliveryTimeout      how long the battery may take to start charging or discharging
 *                             after a cloud session was sent before it is sent again
 */
@ConfigurationProperties("solax.control")
public record ControlProperties(
        List<Transport> workMode,
        List<Transport> exportLimit,
        List<Transport> remoteControl,
        Duration verifyTimeout,
        Duration verifyInterval,
        Duration snapshotCache,
        Duration attributionWindow,
        Duration watchInterval,
        Duration sessionGuardInterval,
        Map<WorkMode, RemoteModeStrategy> remoteModes,
        boolean verifyModeWindows,
        Duration maxWindow,
        Duration deliveryTimeout
) {

    public ControlProperties {
        if (deliveryTimeout == null) {
            deliveryTimeout = Duration.ofMinutes(3);
        }
    }

    /** How a work mode is reached for a time window. */
    public enum RemoteModeStrategy {
        SELF_CONSUME,
        SELF_CONSUME_CHARGE_ONLY,
        PUSH_POWER_ZERO,
        /** No remote control equivalent wanted: write the work mode, restore it afterwards. */
        PERSISTENT;

        public Optional<SolaxCloud.VppMode> vppMode() {
            return switch (this) {
                case SELF_CONSUME -> Optional.of(SolaxCloud.VppMode.SELF_CONSUME);
                case SELF_CONSUME_CHARGE_ONLY -> Optional.of(SolaxCloud.VppMode.SELF_CONSUME_CHARGE_ONLY);
                case PUSH_POWER_ZERO -> Optional.of(SolaxCloud.VppMode.PUSH_POWER_ZERO);
                case PERSISTENT -> Optional.empty();
            };
        }
    }

    public RemoteModeStrategy strategyFor(WorkMode mode) {
        return remoteModes == null ? RemoteModeStrategy.PERSISTENT
                : remoteModes.getOrDefault(mode, RemoteModeStrategy.PERSISTENT);
    }
}
