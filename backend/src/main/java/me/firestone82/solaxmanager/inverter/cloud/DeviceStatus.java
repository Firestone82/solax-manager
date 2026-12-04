package me.firestone82.solaxmanager.inverter.cloud;

import me.firestone82.solaxmanager.inverter.model.WorkMode;

import java.util.Optional;

/**
 * Cloud {@code deviceStatus} codes (API documentation, Appendix 6).
 * <p>
 * The cloud cannot read back the configured work mode; the running status is the closest
 * thing, good enough to display and to spot a remote control session.
 */
public final class DeviceStatus {

    public static final int SELF_USE = 150;
    public static final int FORCE_TIME_USE = 151;
    public static final int BACK_UP = 152;
    public static final int FEED_IN_PRIORITY = 153;
    public static final int VPP_MODE = 130;
    public static final int REMOTE_SOC_TARGET = 1303;
    public static final int REMOTE_PUSH_POWER = 1304;
    public static final int REMOTE_PUSH_ZERO = 1305;
    public static final int REMOTE_SELF_CONSUME = 1306;
    public static final int REMOTE_CHARGE_ONLY = 1307;

    private DeviceStatus() {
    }

    public static Optional<WorkMode> toWorkMode(Integer status) {
        if (status == null) {
            return Optional.empty();
        }

        return switch (status) {
            case SELF_USE -> Optional.of(WorkMode.SELF_USE);
            case BACK_UP -> Optional.of(WorkMode.BACKUP);
            case FEED_IN_PRIORITY -> Optional.of(WorkMode.FEED_IN_PRIORITY);
            case FORCE_TIME_USE -> Optional.of(WorkMode.MANUAL);
            default -> Optional.empty();
        };
    }

    public static boolean isRemoteControl(Integer status) {
        return status != null && (status == VPP_MODE || (status >= 1301 && status <= 1309));
    }

    public static String describe(Integer status) {
        if (status == null) {
            return "neznámý";
        }

        return switch (status) {
            case 100 -> "Čekání";
            case 101 -> "Autotest";
            case 102 -> "Normální";
            case 103 -> "Porucha";
            case 104 -> "Trvalá porucha";
            case 105 -> "Aktualizace firmware";
            case 107 -> "Ostrovní provoz (EPS)";
            case 109 -> "Nečinný";
            case 110 -> "Pohotovost";
            case VPP_MODE -> "Dálkové řízení";
            case 141, 142, 143, 144, 145, 146, 147 -> "Normal Mode(R-" + (status - 140) + ")";
            case SELF_USE -> "Vlastní spotřeba";
            case FORCE_TIME_USE -> "Ruční režim";
            case BACK_UP -> "Záloha";
            case FEED_IN_PRIORITY -> "Priorita dodávky";
            case 1301 -> "Dálkové řízení: výkon";
            case 1302 -> "Dálkové řízení: energie";
            case REMOTE_SOC_TARGET -> "Dálkové řízení: cílové nabití";
            case REMOTE_PUSH_POWER -> "Dálkové řízení: pevný výkon";
            case REMOTE_PUSH_ZERO -> "Dálkové řízení: baterie stojí (priorita dodávky)";
            case REMOTE_SELF_CONSUME -> "Dálkové řízení: vlastní spotřeba";
            case REMOTE_CHARGE_ONLY -> "Dálkové řízení: jen nabíjení (záloha)";
            default -> "stav " + status;
        };
    }
}
