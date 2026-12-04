package me.firestone82.solaxmanager.inverter.control;

/** Published when a selling or charging session ends, for whatever reason. */
public record RemoteSessionEndedEvent(RemoteSession session, String reason) {
}
