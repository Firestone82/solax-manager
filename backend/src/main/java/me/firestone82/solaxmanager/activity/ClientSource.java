package me.firestone82.solaxmanager.activity;

import java.util.Optional;

/**
 * The browser a dashboard action came from. There is no login: the name is whatever the device
 * was called on it, so it says which device it was, not who - and it can be anything.
 *
 * @param name    what the device is called in the dashboard, {@code null} when not named
 * @param device  system and browser, from the User-Agent (e.g. "Android · Chrome")
 * @param address the device's IP address
 */
public record ClientSource(String name, String device, String address) {

    /** Longest device name kept. */
    public static final int MAX_NAME = 40;

    private static final ThreadLocal<ClientSource> CURRENT = new ThreadLocal<>();

    /** The source of the request (or the operation it started) this thread works for. */
    public static Optional<ClientSource> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static void bind(ClientSource source) {
        if (source == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(source);
        }
    }

    public static void unbind() {
        CURRENT.remove();
    }

    public static ClientSource of(String name, String userAgent, String address) {
        return new ClientSource(cleanName(name), describe(userAgent), blankToNull(address));
    }

    /** One line for the log file. */
    public String label() {
        StringBuilder line = new StringBuilder();
        for (String part : new String[]{name, device, address}) {
            if (part != null) {
                line.append(line.isEmpty() ? "" : " · ").append(part);
            }
        }
        return line.toString();
    }

    static String cleanName(String name) {
        if (name == null) {
            return null;
        }
        String clean = name.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip();
        if (clean.isEmpty()) {
            return null;
        }
        return clean.length() > MAX_NAME ? clean.substring(0, MAX_NAME).strip() : clean;
    }

    /** "Android · Chrome", "iPhone · Safari", "Windows · Edge", ... - {@code null} when unknown. */
    static String describe(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return null;
        }
        String ua = userAgent;
        String system = ua.contains("Android") ? "Android"
                : ua.contains("iPhone") ? "iPhone"
                : ua.contains("iPad") ? "iPad"
                : ua.contains("Windows") ? "Windows"
                : ua.contains("Macintosh") || ua.contains("Mac OS X") ? "Mac"
                : ua.contains("CrOS") ? "ChromeOS"
                : ua.contains("Linux") ? "Linux"
                : null;
        String browser = ua.contains("Edg/") || ua.contains("EdgA/") || ua.contains("EdgiOS/") ? "Edge"
                : ua.contains("OPR/") || ua.contains("Opera") ? "Opera"
                : ua.contains("SamsungBrowser/") ? "Samsung Internet"
                : ua.contains("Firefox/") || ua.contains("FxiOS/") ? "Firefox"
                : ua.contains("Chrome/") || ua.contains("CriOS/") ? "Chrome"
                : ua.contains("Safari/") ? "Safari"
                : null;
        if (system == null && browser == null) {
            String first = ua.split("[\\s/]", 2)[0];
            return first.length() > MAX_NAME ? first.substring(0, MAX_NAME) : first;
        }
        if (system == null) {
            return browser;
        }
        return browser == null ? system : system + " · " + browser;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
