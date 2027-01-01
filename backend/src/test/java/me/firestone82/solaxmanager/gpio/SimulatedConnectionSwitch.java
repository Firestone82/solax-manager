package me.firestone82.solaxmanager.gpio;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Test stand-in for the GPIO input, flipped by the tests. */
public class SimulatedConnectionSwitch implements ConnectionSwitch {

    private final List<Consumer<SupplyState>> listeners = new CopyOnWriteArrayList<>();
    private volatile SupplyState state;

    public SimulatedConnectionSwitch(SupplyState initial) {
        this.state = initial;
    }

    @Override
    public SupplyState state() {
        return state;
    }

    public void set(SupplyState newState) {
        if (newState == state) {
            return;
        }
        state = newState;
        listeners.forEach(listener -> listener.accept(newState));
    }

    /** An edge the input reports without the state changing - contact bounce. */
    public void bounce() {
        listeners.forEach(listener -> listener.accept(state));
    }

    @Override
    public void addListener(Consumer<SupplyState> listener) {
        listeners.add(listener);
    }

    @Override
    public boolean isFixed() {
        return false;
    }
}
