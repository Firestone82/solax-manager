package me.firestone82.solaxmanager.common;

import java.util.Locale;

public final class Numbers {

    private Numbers() {
    }

    public static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    /** Czech decimal comma - these strings end up in the activity history the family reads. */
    private static final Locale CZECH = Locale.forLanguageTag("cs-CZ");

    public static String fmt(double value) {
        return String.format(CZECH, "%.2f", value);
    }

    public static String fmt1(double value) {
        return String.format(CZECH, "%.1f", value);
    }

    /** "1 čtvrthodina", "3 čtvrthodiny", "7 čtvrthodin". */
    public static String quarters(int count) {
        String noun = count == 1 ? "čtvrthodina" : count >= 2 && count <= 4 ? "čtvrthodiny" : "čtvrthodin";
        return count + " " + noun;
    }

    /** Accusative, as in "po 1 čtvrthodinu", "na 3 čtvrthodiny", "na 7 čtvrthodin". */
    public static String quartersAccusative(int count) {
        String noun = count == 1 ? "čtvrthodinu" : count >= 2 && count <= 4 ? "čtvrthodiny" : "čtvrthodin";
        return count + " " + noun;
    }
}
