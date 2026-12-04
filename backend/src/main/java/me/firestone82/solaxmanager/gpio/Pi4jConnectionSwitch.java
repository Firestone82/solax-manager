package me.firestone82.solaxmanager.gpio;

import com.pi4j.Pi4J;
import com.pi4j.context.Context;
import com.pi4j.io.gpio.digital.DigitalInput;
import com.pi4j.io.gpio.digital.DigitalState;
import com.pi4j.io.gpio.digital.PullResistance;

import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** The supply switch on a Raspberry Pi GPIO input, through Pi4J (gpiod provider). */
public class Pi4jConnectionSwitch implements ConnectionSwitch, AutoCloseable {

    private final Context pi4j;
    private final DigitalInput input;

    public Pi4jConnectionSwitch(GpioProperties properties) {
        this.pi4j = Pi4J.newAutoContext();
        this.input = pi4j.create(DigitalInput.newConfigBuilder(pi4j)
                .id("connection-switch")
                .name("Supply selection switch")
                .address(properties.connectionSwitchPin())
                .pull(PullResistance.PULL_DOWN)
                .debounce(properties.debounce().toMillis(), TimeUnit.MILLISECONDS)
                .build());
    }

    @Override
    public SupplyState state() {
        return toSupply(input.state());
    }

    @Override
    public void addListener(Consumer<SupplyState> listener) {
        input.addListener(event -> listener.accept(toSupply(event.state())));
    }

    @Override
    public boolean isFixed() {
        return false;
    }

    @Override
    public void close() {
        pi4j.shutdown();
    }

    private static SupplyState toSupply(DigitalState state) {
        return state == DigitalState.LOW ? SupplyState.LOW : SupplyState.HIGH;
    }
}
