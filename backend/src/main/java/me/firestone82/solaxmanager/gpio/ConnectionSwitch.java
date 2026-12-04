package me.firestone82.solaxmanager.gpio;

import java.util.function.Consumer;

public interface ConnectionSwitch {

    SupplyState state();

    /** Called on every change, on whatever thread the GPIO library uses. */
    void addListener(Consumer<SupplyState> listener);

    /** No GPIO input behind it - the state is the configured default and never changes. */
    boolean isFixed();
}
