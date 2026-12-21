package com.prashant977.orbit.engine;

/**
 * Queue watchdog decisions (v2.7), pure Java for sandbox tests.
 *
 * Video evidence: diagnostics showed "Queue: running · current=—
 * · pending=0" while a heard command never executed — a running
 * flag with no current task, and no terminal Heard/Failed stage.
 * The old watchdog only looked at a running task's age, so the
 * ghost state was invisible to it. Every inconsistent queue state
 * now has a named recovery, and every task reaches a terminal
 * Done/Failed stage:
 *
 *  - RUNNING_NO_CURRENT: taskRunning flag set but current==null
 *    (and nothing pending): clear the flag, report Failed(reason),
 *    return to listening. Never "running" with nothing running.
 *  - START_PENDING: pending tasks exist but nothing is running
 *    and the queue is not paused: start the next task instead of
 *    leaving heard commands queued forever.
 *  - GHOST_CURRENT: a current task exists but nothing is running
 *    it (finished/cancelled without clearing): fail it visibly and
 *    move the queue on.
 *  - STALE_TASK: running past its deadline (+grace) or an absolute
 *    cap: fail visibly with the phase, move on.
 *  - NONE: consistent state (idle, paused with pending, or a task
 *    running inside its deadline).
 */
public final class QueueWatchdog {

    public enum Action {
        NONE,
        RUNNING_NO_CURRENT,
        START_PENDING,
        GHOST_CURRENT,
        STALE_TASK
    }

    /** Grace past the armed deadline before a task is stale. */
    public static final long DEADLINE_GRACE_MS = 15_000L;
    /** Absolute cap: no task may run longer than this, ever. */
    public static final long ABSOLUTE_CAP_MS = 180_000L;

    private QueueWatchdog() {}

    public static Action evaluate(boolean taskRunning,
                                  boolean hasCurrent,
                                  int pendingCount,
                                  boolean paused,
                                  long taskStartedAtMs,
                                  long deadlineAtMs,
                                  long nowMs) {
        if (taskRunning && !hasCurrent) {
            // The exact video state. Even with pending work the flag
            // is lying: clear it; pending then starts via START_PENDING
            // on the next pass / processNextTask.
            return Action.RUNNING_NO_CURRENT;
        }
        if (taskRunning && hasCurrent) {
            if (paused) return Action.NONE;
            long elapsed = taskStartedAtMs <= 0 ? 0
                    : nowMs - taskStartedAtMs;
            boolean pastDeadline = deadlineAtMs > 0
                    && nowMs > deadlineAtMs + DEADLINE_GRACE_MS;
            if (pastDeadline || elapsed > ABSOLUTE_CAP_MS) {
                return Action.STALE_TASK;
            }
            return Action.NONE;
        }
        // Nothing running.
        if (hasCurrent) return Action.GHOST_CURRENT;
        if (pendingCount > 0 && !paused) return Action.START_PENDING;
        return Action.NONE;
    }

    /** Plain-language reason shown in diagnostics/trace/caption. */
    public static String reason(Action action, String phase,
                                long elapsedMs) {
        switch (action) {
            case RUNNING_NO_CURRENT:
                return "queue running dikha raha tha par koi task "
                        + "chal hi nahi raha tha — clear karke sun "
                        + "raha hun";
            case START_PENDING:
                return "queue me task pada tha par start nahi hua "
                        + "tha — ab chala raha hun";
            case GHOST_CURRENT:
                return "atka hua purana task clear kiya, queue aage "
                        + "badhi";
            case STALE_TASK:
                return "task timeout: " + (phase == null || phase.isEmpty()
                        ? "planning" : phase) + " "
                        + Math.max(0, elapsedMs / 1000)
                        + "s me complete nahi hua — Failed, queue aage";
            default:
                return "";
        }
    }
}
