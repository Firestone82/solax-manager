package me.firestone82.solaxmanager.inverter.control;

import me.firestone82.solaxmanager.inverter.model.Transport;
import me.firestone82.solaxmanager.inverter.model.WorkMode;

import java.time.Instant;

public record ModeChange(long id, Instant ts, WorkMode from, WorkMode to, String origin, Transport transport) {
}
