package me.firestone82.solaxmanager.operation;

import me.firestone82.solaxmanager.activity.ClientSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;

/** The operations started from the dashboard, kept for an hour after they end. */
@Component
public class Operations {

    private static final Logger log = LoggerFactory.getLogger(Operations.class);
    private static final Duration KEEP = Duration.ofHours(1);

    /** What an operation ends with. */
    public record Outcome(boolean ok, String message) {
    }

    private final Map<String, Operation> operations = new ConcurrentHashMap<>();
    private final Clock clock;

    public Operations(Clock clock) {
        this.clock = clock;
    }

    /**
     * Runs {@code work} on {@code executor} as an operation; its steps come from {@link Progress}
     * and from {@code work} itself through the operation it is given.
     */
    public Operation submit(ExecutorService executor, String title, String firstStep, Function<Operation, Outcome> work) {
        Operation operation = start(title);
        operation.step(firstStep);
        // what the operation changes is logged as coming from the device that asked for it
        ClientSource source = ClientSource.current().orElse(null);
        executor.submit(() -> {
            ClientSource.bind(source);
            try {
                run(operation, work);
            } finally {
                ClientSource.unbind();
            }
        });
        return operation;
    }

    /** Runs {@code work} as an operation on the calling thread. */
    public Operation runHere(String title, String firstStep, Function<Operation, Outcome> work) {
        Operation operation = start(title);
        operation.step(firstStep);
        run(operation, work);
        return operation;
    }

    public Optional<Operation.View> find(String id) {
        return Optional.ofNullable(operations.get(id)).map(Operation::view);
    }

    private Operation start(String title) {
        operations.values().removeIf(o -> o.finishedBefore(clock.instant().minus(KEEP)));
        Operation operation = new Operation(UUID.randomUUID().toString(), title, clock);
        operations.put(operation.id(), operation);
        return operation;
    }

    private void run(Operation operation, Function<Operation, Outcome> work) {
        Progress.bind(operation);
        try {
            Outcome outcome = work.apply(operation);
            operation.finish(outcome.ok(), outcome.message());
        } catch (RuntimeException e) {
            log.warn("Operation | '{}' failed: {}", operation.view().title(), e.getMessage(), e);
            operation.finish(false, e.getMessage());
        } finally {
            Progress.unbind();
        }
    }
}
