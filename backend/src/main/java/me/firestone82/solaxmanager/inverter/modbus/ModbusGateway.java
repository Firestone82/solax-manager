package me.firestone82.solaxmanager.inverter.modbus;

import jakarta.annotation.PreDestroy;
import me.firestone82.solaxmanager.activity.ActionLog;
import me.firestone82.solaxmanager.activity.ActionType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Every Modbus request goes through here, and here are the protections that exist because
 * the far end is real hardware:
 * <ul>
 *   <li><b>one at a time, spaced out</b> - a single worker thread, at least
 *       {@code request-delay} between requests; the inverter drops faster ones;</li>
 *   <li><b>idle recycling</b> - the inverter closes idle connections without telling anyone,
 *       so a connection idle longer than {@code idle-timeout} is re-opened before use;</li>
 *   <li><b>retries</b> - the SolaX dongle now and then does not answer in time or answers with
 *       another request's data, so a read is tried up to {@value #READ_ATTEMPTS} times and a
 *       write {@value #WRITE_ATTEMPTS} times, each time on a fresh connection; only a request
 *       that fails every time counts as a failure;</li>
 *   <li><b>failure limit</b> - {@code max-consecutive-failures} failed requests in a row stop
 *       the application;</li>
 *   <li><b>write budget</b> - at most {@code max-writes-per-window} writes per
 *       {@code write-window}, counted across restarts; running out stops the application.</li>
 * </ul>
 */
@Component
public class ModbusGateway {

    private static final Logger log = LoggerFactory.getLogger(ModbusGateway.class);
    private static final String MODULE = "modbus";

    static final int READ_ATTEMPTS = 3;
    /** A write is repeated once only: a lost acknowledgement may mean it already happened. */
    static final int WRITE_ATTEMPTS = 2;

    private final ModbusTransport transport;
    private final ModbusProperties properties;
    private final WriteBudget budget;
    private final SafetyShutdown safety;
    private final ActionLog actions;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "modbus");
        thread.setDaemon(true);
        return thread;
    });

    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private static final Duration READ_ALERT_INTERVAL = Duration.ofMinutes(15);
    private final Clock clock;
    private Instant nextReadAlert = Instant.MIN;
    private int suppressedReadFailures;
    private volatile long lastRequestAt = 0;

    public ModbusGateway(ModbusTransport transport, ModbusProperties properties, WriteBudget budget, SafetyShutdown safety,
                         ActionLog actions, Clock clock) {
        this.transport = transport;
        this.properties = properties;
        this.budget = budget;
        this.safety = safety;
        this.actions = actions;
        this.clock = clock;
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
        transport.close();
    }

    public Optional<int[]> readHolding(String name, int address, int count) {
        return submit("read " + name, true, () -> transport.readHolding(properties.unitId(), address, count));
    }

    public Optional<int[]> readInput(String name, int address, int count) {
        return submit("read " + name, true, () -> transport.readInput(properties.unitId(), address, count));
    }

    /**
     * Writes a register that changes a setting. Counted against the write budget.
     *
     * @return true when the inverter acknowledged the write
     */
    public boolean write(String name, int address, int value) {
        WriteBudget.Decision decision = budget.tryAcquire(name, value);

        switch (decision) {
            case EXHAUSTED -> {
                log.error("Modbus write budget exhausted ({} writes per {}), refusing to write {} = {}",
                        budget.limit(), properties.writeWindow(), name, value);
                safety.shutdown("Modbus write budget exhausted - " + budget.limit() + " writes within "
                        + properties.writeWindow().toHours() + " h");
                return false;
            }
            case EXHAUSTED_BEFORE_START -> {
                log.error("Modbus write budget was used up before this start, refusing to write {} = {} (next write possible at {})",
                        name, value, budget.nextFreeAt().map(Object::toString).orElse("?"));
                return false;
            }
            case GRANTED -> {
                // fall through to the write
            }
        }

        log.info("Modbus | write {} (0x{}) = {} [budget {}/{}]", name, hex(address), value, budget.used(), budget.limit());
        return submit("write " + name, false, () -> {
            transport.writeSingle(properties.unitId(), address, value);
            return Boolean.TRUE;
        }).orElse(false);
    }

    /**
     * A write that unlocks the inverter rather than changing a setting (the password register).
     * Not counted: it is repeated on every start and wears nothing.
     */
    public boolean writeUncounted(String name, int address, int value) {
        return submit("write " + name, false, () -> {
            transport.writeSingle(properties.unitId(), address, value);
            return Boolean.TRUE;
        }).orElse(false);
    }

    public int consecutiveFailures() {
        return consecutiveFailures.get();
    }

    private <T> Optional<T> submit(String description, boolean read, Callable<T> request) {
        int attempts = read ? READ_ATTEMPTS : WRITE_ATTEMPTS;
        Future<T> future = worker.submit(() -> execute(description, read, attempts, request));

        // every attempt may wait for a connection and an answer, with a pause before each
        long timeout = (properties.timeout().toMillis() * 2 + properties.requestDelay().toMillis()) * attempts + 1000;
        if (read) {
            timeout += properties.requestDelay().toMillis() * attempts * (attempts - 1) / 2;
        }

        try {
            T result = future.get(timeout, TimeUnit.MILLISECONDS);
            consecutiveFailures.set(0);
            return Optional.ofNullable(result);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof ModbusException failure) {
                reportFailure(description, failure.getMessage(), read, failure.isConnectionProblem());
            } else {
                log.warn("Modbus | {} failed", description, cause);
            }
            recordFailure();
        } catch (TimeoutException e) {
            future.cancel(true);
            reportFailure(description, "vypršel časový limit", read, true);
            recordFailure();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Modbus | {} interrupted", description);
        }

        return Optional.empty();
    }

    private synchronized void reportFailure(String description, String message, boolean read, boolean connectionProblem) {
        String detail = description + ": " + message;
        if (read) {
            Instant now = clock.instant();
            if (now.isBefore(nextReadAlert)) {
                suppressedReadFailures++;
                log.debug("Modbus | {}", detail);
                return;
            }
            nextReadAlert = now.plus(READ_ALERT_INTERVAL);
            if (suppressedReadFailures > 0) {
                detail += " (další chyby čtení od posledního hlášení: " + suppressedReadFailures + ")";
                suppressedReadFailures = 0;
            }
        }
        if (connectionProblem || read) {
            actions.failed(MODULE, ActionType.ERROR, "Modbus neodpovídá správně", detail);
        } else {
            log.warn("Modbus | {}", detail);
        }
    }

    /** Runs on the worker thread. */
    private <T> T execute(String description, boolean read, int attempts, Callable<T> request) throws Exception {
        long wait = lastRequestAt + properties.requestDelay().toMillis() - System.currentTimeMillis();
        if (wait > 0) {
            Thread.sleep(wait);
        }

        try {
            if (transport.isOpen() && System.currentTimeMillis() - lastRequestAt > properties.idleTimeout().toMillis()) {
                log.debug("Modbus | recycling a connection idle for more than {}", properties.idleTimeout());
                transport.close();
            }

            for (int attempt = 1; ; attempt++) {
                if (!transport.isOpen()) {
                    transport.open();
                }

                try {
                    T result = request.call();
                    if (attempt > 1) {
                        log.debug("Modbus | {} succeeded on attempt {}", description, attempt);
                    }
                    return result;
                } catch (ModbusException e) {
                    if (attempt >= attempts || !e.isConnectionProblem()) {
                        throw e;
                    }

                    log.debug("Modbus | {}: {} - reconnecting and trying again ({}/{})", description, e.getMessage(), attempt + 1, attempts);
                    transport.close();
                    long delay = properties.requestDelay().toMillis();
                    Thread.sleep(read ? delay * (attempt + 1) : delay);
                }
            }
        } finally {
            lastRequestAt = System.currentTimeMillis();
        }
    }

    private void recordFailure() {
        int failures = consecutiveFailures.incrementAndGet();

        if (failures >= properties.maxConsecutiveFailures()) {
            safety.shutdown(failures + " consecutive Modbus failures - the inverter is not responding");
        }
    }

    private static String hex(int address) {
        return String.format(Locale.ROOT, "%04X", address);
    }
}
