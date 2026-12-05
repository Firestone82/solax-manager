package me.firestone82.solaxmanager.operation;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One thing started from the dashboard - setting a mode, cancelling a sale - and the steps it
 * went through, so the dashboard can show what is happening while the inverter is reached.
 */
public final class Operation {

    public enum State {RUNNING, DONE, FAILED}

    public record Step(String text, State state, Instant at) {
    }

    /** What the dashboard reads. */
    public record View(String id, String title, Instant startedAt, Instant finishedAt, State state, String message,
                       List<Step> steps) {
    }

    private final String id;
    private final String title;
    private final Clock clock;
    private final Instant startedAt;
    private final List<Step> steps = new ArrayList<>();
    private State state = State.RUNNING;
    private String message;
    private Instant finishedAt;

    Operation(String id, String title, Clock clock) {
        this.id = id;
        this.title = title;
        this.clock = clock;
        this.startedAt = clock.instant();
    }

    public String id() {
        return id;
    }

    /** Starts the next step; the one before it is done. Repeating the current step is ignored. */
    public synchronized void step(String text) {
        if (state != State.RUNNING) {
            return;
        }
        if (!steps.isEmpty()) {
            Step last = steps.getLast();
            if (last.state() == State.RUNNING) {
                if (last.text().equals(text)) {
                    return;
                }
                steps.set(steps.size() - 1, new Step(last.text(), State.DONE, last.at()));
            }
        }
        steps.add(new Step(text, State.RUNNING, clock.instant()));
    }

    /** Adds a finished step in front of the running one. */
    public synchronized void doneBefore(String text) {
        if (state != State.RUNNING) {
            return;
        }
        int at = !steps.isEmpty() && steps.getLast().state() == State.RUNNING ? steps.size() - 1 : steps.size();
        steps.add(at, new Step(text, State.DONE, clock.instant()));
    }

    /** The current step did not work out; the operation goes on with the next one. */
    public synchronized void stepFailed(String text) {
        if (state != State.RUNNING || steps.isEmpty()) {
            return;
        }
        Step last = steps.getLast();
        if (last.state() == State.RUNNING) {
            steps.set(steps.size() - 1, new Step(text == null ? last.text() : last.text() + " – " + text, State.FAILED, last.at()));
        }
    }

    public synchronized void finish(boolean ok, String message) {
        if (state != State.RUNNING) {
            return;
        }
        if (!steps.isEmpty() && steps.getLast().state() == State.RUNNING) {
            Step last = steps.getLast();
            steps.set(steps.size() - 1, new Step(last.text(), ok ? State.DONE : State.FAILED, last.at()));
        }
        this.state = ok ? State.DONE : State.FAILED;
        this.message = message;
        this.finishedAt = clock.instant();
    }

    synchronized boolean finishedBefore(Instant moment) {
        return finishedAt != null && finishedAt.isBefore(moment);
    }

    public synchronized View view() {
        return new View(id, title, startedAt, finishedAt, state, message, List.copyOf(steps));
    }
}
