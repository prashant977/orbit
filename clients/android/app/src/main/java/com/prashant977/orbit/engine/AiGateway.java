package com.prashant977.orbit.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * Single-flight gateway for the local llama-server.
 *
 * llama.cpp on the Nothing Phone 1 effectively serves ONE generation at a
 * time. v0.7 screenshot evidence: repeated Code Studio taps spawned many
 * parallel HTTP requests that queued inside llama-server, starved the task
 * planner, and produced the 45s AiTimeoutException. This gateway makes
 * that impossible inside Orbit:
 *
 *  - Only one AI HTTP request (planner OR Code Studio) runs at a time.
 *  - Task planner has priority: if Code Studio is generating when a task
 *    needs planning, the Code Studio request is cancelled (its cancel
 *    action disconnects the HTTP connection) and the planner proceeds.
 *  - Identical chat asks are deduplicated (rejected while the same
 *    prompt is active/queued instead of flooding the server).
 *  - A newer chat ask supersedes an older QUEUED chat ask.
 *  - Queued planner requests run before queued Code Studio requests.
 *
 * Pure Java (no Android APIs) so it is unit-testable on the JVM.
 */
public final class AiGateway {

    public enum Priority { PLANNER, CODE_STUDIO }

    /** Same request already active/queued; caller should not retry blindly. */
    public static final class DuplicateRequestException extends Exception {
        DuplicateRequestException(String message) { super(message); }
    }

    /** Request was cancelled/superseded/preempted before or while waiting. */
    public static final class CancelledException extends Exception {
        CancelledException(String message) { super(message); }
    }

    private static final class Entry {
        final Priority priority;
        final String label;
        final String dedupeKey;
        final long enqueuedAt = System.currentTimeMillis();
        boolean granted;
        boolean cancelled;
        String cancelReason = "";
        Runnable cancelAction;

        Entry(Priority priority, String label, String dedupeKey) {
            this.priority = priority;
            this.label = label == null ? "" : label;
            this.dedupeKey = dedupeKey == null ? "" : dedupeKey;
        }
    }

    /** Held while the single AI request runs. Close to release the slot. */
    public static final class Lease implements AutoCloseable {
        private final AiGateway gateway;
        private final Entry entry;
        public final long waitedMs;
        public final boolean wasQueued;
        private boolean closed;

        Lease(AiGateway gateway, Entry entry, long waitedMs, boolean wasQueued) {
            this.gateway = gateway;
            this.entry = entry;
            this.waitedMs = waitedMs;
            this.wasQueued = wasQueued;
        }

        /**
         * Register how to abort the in-flight HTTP call (disconnect).
         * Invoked if a planner request preempts this Code Studio request,
         * or cancelActive() is called. If already cancelled, runs now.
         */
        public void setCancelAction(Runnable action) {
            Runnable runNow = null;
            synchronized (gateway) {
                entry.cancelAction = action;
                if (entry.cancelled) runNow = action;
            }
            if (runNow != null) {
                try { runNow.run(); } catch (Throwable ignored) {}
            }
        }

        public boolean isCancelled() {
            synchronized (gateway) { return entry.cancelled; }
        }

        @Override public void close() {
            synchronized (gateway) {
                if (closed) return;
                closed = true;
                if (gateway.active == entry) gateway.active = null;
                gateway.grantNextLocked();
                gateway.notifyAll();
            }
        }
    }

    private Entry active;
    private final List<Entry> queue = new ArrayList<>();

    public synchronized boolean isBusy() { return active != null; }

    public synchronized String statusSummary() {
        if (active == null) return queue.isEmpty()
                ? "AI gateway: idle" : "AI gateway: idle, queued=" + queue.size();
        return "AI gateway: running " + active.priority + " \"" + active.label
                + "\"" + (queue.isEmpty() ? "" : ", queued=" + queue.size());
    }

    /**
     * Block until this request owns the single AI slot.
     *
     * @param waitTimeoutMs max time to wait in queue (<=0 = wait forever;
     *                      callers pass their AI timeout so a queued
     *                      request fails terminally instead of hanging)
     */
    public Lease acquire(Priority priority, String label, String dedupeKey,
                         long waitTimeoutMs) throws Exception {
        Entry entry = new Entry(priority, label, dedupeKey);
        long started = System.currentTimeMillis();
        boolean wasQueued = false;
        Runnable preemptAction = null;
        synchronized (this) {
            // Dedupe identical chat asks (active or queued).
            if (priority == Priority.CODE_STUDIO && !entry.dedupeKey.isEmpty()) {
                if (active != null && entry.dedupeKey.equals(active.dedupeKey)) {
                    throw new DuplicateRequestException(
                            "Same chat AI request already running; "
                                    + "duplicate ignored (single-flight).");
                }
                for (Entry queued : queue) {
                    if (entry.dedupeKey.equals(queued.dedupeKey)) {
                        throw new DuplicateRequestException(
                                "Same chat AI request already queued; "
                                        + "duplicate ignored (single-flight).");
                    }
                }
                // Newer chat ask supersedes older queued ones.
                for (Entry queued : queue) {
                    if (queued.priority == Priority.CODE_STUDIO && !queued.cancelled) {
                        queued.cancelled = true;
                        queued.cancelReason = "superseded by a newer chat ask";
                    }
                }
            }
            if (active == null && queue.isEmpty()) {
                active = entry;
                entry.granted = true;
                return new Lease(this, entry, 0, false);
            }
            wasQueued = true;
            // Planner preempts an active Code Studio generation: cancel its
            // HTTP call so llama-server's single slot frees immediately.
            if (priority == Priority.PLANNER && active != null
                    && active.priority == Priority.CODE_STUDIO
                    && !active.cancelled) {
                active.cancelled = true;
                active.cancelReason = "preempted by task planner";
                preemptAction = active.cancelAction;
            }
            queue.add(entry);
            grantNextLocked();
        }
        if (preemptAction != null) {
            try { preemptAction.run(); } catch (Throwable ignored) {}
        }
        synchronized (this) {
            long deadline = waitTimeoutMs <= 0 ? Long.MAX_VALUE
                    : started + waitTimeoutMs;
            while (!entry.granted) {
                if (entry.cancelled) {
                    queue.remove(entry);
                    throw new CancelledException("AI request cancelled: "
                            + entry.cancelReason);
                }
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    queue.remove(entry);
                    throw new CancelledException(
                            "AI gateway queue wait timed out after "
                                    + waitTimeoutMs + "ms (" + statusSummary() + ")");
                }
                try {
                    wait(Math.min(remaining, 1000));
                } catch (InterruptedException e) {
                    queue.remove(entry);
                    Thread.currentThread().interrupt();
                    throw new CancelledException("AI request interrupted while queued");
                }
            }
            return new Lease(this, entry,
                    System.currentTimeMillis() - started, wasQueued);
        }
    }

    /** Grant the slot to the highest-priority queued entry, if free. */
    private void grantNextLocked() {
        if (active != null) return;
        Entry next = null;
        for (Entry queued : queue) {
            if (queued.cancelled) continue;
            if (queued.priority == Priority.PLANNER) { next = queued; break; }
            if (next == null) next = queued;
        }
        if (next != null) {
            queue.remove(next);
            active = next;
            next.granted = true;
        }
        // Drop cancelled entries so the queue cannot grow unboundedly.
        queue.removeIf(e -> e.cancelled);
    }

    /** Cancel the active request (user cancel / watchdog). */
    public void cancelActive(String reason) {
        Runnable action;
        synchronized (this) {
            if (active == null) return;
            active.cancelled = true;
            active.cancelReason = reason == null ? "cancelled" : reason;
            action = active.cancelAction;
        }
        if (action != null) {
            try { action.run(); } catch (Throwable ignored) {}
        }
    }

    /** Cancel queued chat asks (planner work takes precedence). */
    public synchronized void cancelQueuedCodeStudio(String reason) {
        for (Entry queued : queue) {
            if (queued.priority == Priority.CODE_STUDIO) {
                queued.cancelled = true;
                queued.cancelReason = reason == null ? "cancelled" : reason;
            }
        }
        notifyAll();
    }
}
