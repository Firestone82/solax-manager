package me.firestone82.solaxmanager.inverter.modbus;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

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
 *       so a connection idle longer than {@code idle-timeout} is re-opened before use, and a
 *       request that still hits a dead socket is retried once on a fresh one;</li>
 *   <li><b>failure limit</b> - {@code max-consecutive-failures} failed requests in a row stop
 *       the application;</li>
 *   <li><b>write budget</b> - at most {@code max-writes-per-window} writes per
 *       {@code write-window}, counted across restarts; running out stops the application.</li>
 * </ul>
 */
@Component
public class ModbusGateway {

    private static final Logger log = LoggerFactory.getLogger(ModbusGateway.class);

    private final ModbusTransport transport;
    private final ModbusProperties properties;
    private final WriteBudget budget;
    private final SafetyShutdown safety;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "modbus");
        thread.setDaemon(true);
        return thread;
    });

    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private volatile long lastRequestAt = 0;

    public ModbusGateway(ModbusTransport transport, ModbusProperties properties, WriteBudget budget, SafetyShutdown safety) {
        this.transport = transport;
        this.properties = properties;
        this.budget = budget;
        this.safety = safety;
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
        transport.close();
    }

    public Optional<int[]> readHolding(String name, int address, int count) {
        return submit("read " + name, () -> transport.readHolding(properties.unitId(), address, count));
    }

    public Optional<int[]> readInput(String name, int address, int count) {
        return submit("read " + name, () -> transport.readInput(properties.unitId(), address, count));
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
        return submit("write " + name, () -> {
            transport.writeSingle(properties.unitId(), address, value);
            return Boolean.TRUE;
        }).orElse(false);
    }

    /**
     * A write that unlocks the inverter rather than changing a setting (the password register).
     * Not counted: it is repeated on every start and wears nothing.
     */
    public boolean writeUncounted(String name, int address, int value) {
        return submit("write " + name, () -> {
            transport.writeSingle(properties.unitId(), address, value);
            return Boolean.TRUE;
        }).orElse(false);
    }

    public int consecutiveFailures() {
        return consecutiveFailures.get();
    }

    private <T> Optional<T> submit(String description, Callable<T> request) {
        Future<T> future = worker.submit(() -> execute(request));

        long timeout = properties.timeout().toMillis() * 3 + properties.requestDelay().toMillis() * 2 + 1000;

        try {
            T result = future.get(timeout, TimeUnit.MILLISECONDS);
            consecutiveFailures.set(0);
            return Optional.ofNullable(result);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            log.warn("Modbus | {} failed: {}", description, cause.getMessage());
            recordFailure();
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("Modbus | {} timed out", description);
            recordFailure();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Modbus | {} interrupted", description);
        }

        return Optional.empty();
    }

    /** Runs on the worker thread. */
    private <T> T execute(Callable<T> request) throws Exception {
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
                    return request.call();
                } catch (ModbusException e) {
                    if (attempt >= 2 || !e.isConnectionProblem()) {
                        throw e;
                    }

                    log.debug("Modbus | {} - reconnecting and retrying once", e.getMessage());
                    transport.close();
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
