package com.ziad.phonebackup.core;

/**
 * The one rule that keeps the bot answering: one bad update must never take the
 * rest of them with it.
 *
 * This class holds nothing but the loop body, and it deliberately imports nothing
 * from Android, so the rule can be run and proven on a plain JVM instead of being
 * taken on faith. It runs every update in order; whatever one update throws -
 * an Exception, an Error, anything - is reported through the failure sink and the
 * next update still runs.
 */
public final class Poller {

    /** one update's work */
    public interface Step {
        void run(int index) throws Throwable;
    }

    /** told about a failure, after that update has been closed */
    public interface Failure {
        void onFailure(int index, Throwable error);
    }

    /** how a batch ended: [0] = handled, [1] = failed */
    public static final int HANDLED = 0;
    public static final int FAILED = 1;

    private Poller() {
    }

    /**
     * Runs every step, isolating each one. The failure sink itself is guarded too:
     * a sink that throws cannot stop the remaining updates.
     */
    public static int[] run(int count, Step step, Failure onFailure) {
        int[] result = new int[]{0, 0};
        for (int i = 0; i < count; i++) {
            try {
                step.run(i);
                result[HANDLED]++;
            } catch (Throwable t) {
                result[FAILED]++;
                if (onFailure != null) {
                    try {
                        onFailure.onFailure(i, t);
                    } catch (Throwable ignored) {
                        /* reporting a failure must not become one */
                    }
                }
            }
        }
        return result;
    }
}
