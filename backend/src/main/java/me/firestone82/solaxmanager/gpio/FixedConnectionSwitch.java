package me.firestone82.solaxmanager.gpio;

import java.util.function.Consumer;

/** Without a Raspberry Pi there is no supply switch to read: the state is fixed. */
public class FixedConnectionSwitch implements ConnectionSwitch {

    private final SupplyState state;

    public FixedConnectionSwitch(SupplyState state) {
        this.state = state;
    }

    @Override
    public SupplyState state() {
        return state;
    }

    @Override
    public void addListener(Consumer<SupplyState> listener) {
        // never changes
    }

    @Override
    public boolean isFixed() {
        return true;
    }
}
