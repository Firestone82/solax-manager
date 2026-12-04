package me.firestone82.solaxmanager.api;

import me.firestone82.solaxmanager.inverter.model.WorkMode;

final class Labels {

    private Labels() {
    }

    static String mode(WorkMode mode) {
        if (mode == null) {
            return "neznámý";
        }
        return mode.label();
    }
}
