package me.firestone82.solaxmanager.operation;

/**
 * Lets code deep down - the cloud client, the transport chain - report what it is doing to the
 * operation the current thread runs for, without passing it around. Outside an operation (the
 * automation on its schedule) the calls do nothing.
 */
public final class Progress {

    private static final ThreadLocal<Operation> CURRENT = new ThreadLocal<>();

    private Progress() {
    }

    public static void step(String text) {
        Operation operation = CURRENT.get();
        if (operation != null) {
            operation.step(text);
        }
    }

    /** Records something that already happened as a finished step before the running one. */
    public static void done(String text) {
        Operation operation = CURRENT.get();
        if (operation != null) {
            operation.doneBefore(text);
        }
    }

    /** The step running now did not work out - {@code why} is added to it. */
    public static void stepFailed(String why) {
        Operation operation = CURRENT.get();
        if (operation != null) {
            operation.stepFailed(why);
        }
    }

    static void bind(Operation operation) {
        CURRENT.set(operation);
    }

    static void unbind() {
        CURRENT.remove();
    }
}
