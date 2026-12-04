package me.firestone82.solaxmanager.inverter.modbus;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Stops the application when something is wrong enough that continuing could harm the
 * hardware. The exit code is non-zero, so systemd ({@code Restart=on-failure}) starts it
 * again a little later.
 */
@Component
public class SafetyShutdown {

    private static final Logger log = LoggerFactory.getLogger(SafetyShutdown.class);

    private final ApplicationContext context;
    private final AtomicBoolean triggered = new AtomicBoolean(false);

    public SafetyShutdown(ApplicationContext context) {
        this.context = context;
    }

    public void shutdown(String reason) {
        if (!triggered.compareAndSet(false, true)) {
            return;
        }

        log.error("==================================================================");
        log.error(" SAFETY SHUTDOWN: {}", reason);
        log.error("==================================================================");

        // Not on the calling thread: that is usually the Modbus worker, which the shutdown
        // itself waits for.
        Thread thread = new Thread(() -> {
            int code = SpringApplication.exit(context, () -> 1);
            System.exit(code);
        }, "safety-shutdown");
        thread.setDaemon(false);
        thread.start();
    }

    public boolean isTriggered() {
        return triggered.get();
    }
}
