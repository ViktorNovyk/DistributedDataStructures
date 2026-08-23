package com.example.ds.raft.core;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Bounded, term-qualified client completions. RaftNode owns registration and
 * resolution under its state lock; registry synchronization only protects a
 * timeout racing an application or step-down transition.
 */
final class PendingCommandRegistry {

    private final Duration timeout;
    private final ElectionTimer.Scheduler scheduler;
    private final Map<LogPosition, PendingCommand> pending = new LinkedHashMap<>();

    PendingCommandRegistry(Duration timeout, ElectionTimer.Scheduler scheduler) {
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    synchronized CompletableFuture<LogEntry> reserve(LogEntry entry) {
        Objects.requireNonNull(entry, "entry");
        LogPosition position = new LogPosition(entry.index(), entry.term());
        if (pending.containsKey(position)) {
            throw new IllegalStateException("a client completion is already registered for " + position);
        }

        CompletableFuture<LogEntry> completion = new CompletableFuture<>();
        PendingCommand pendingCommand = new PendingCommand(entry, completion);
        pending.put(position, pendingCommand);
        return completion;
    }

    synchronized void activate(LogEntry entry) {
        LogPosition position = new LogPosition(entry.index(), entry.term());
        PendingCommand pendingCommand = pending.get(position);
        if (pendingCommand != null && pendingCommand.timeoutTask == null) {
            pendingCommand.timeoutTask = scheduler.schedule(timeout, () -> timeout(position, pendingCommand));
        }
    }

    synchronized void completeApplied(LogEntry entry) {
        PendingCommand pendingCommand = pending.remove(new LogPosition(entry.index(), entry.term()));
        if (pendingCommand != null) {
            pendingCommand.complete(entry);
        }
    }

    synchronized void failFrom(long firstRemovedIndex, RuntimeException failure) {
        if (firstRemovedIndex <= 0) {
            throw new IllegalArgumentException("first removed index must be positive");
        }
        Objects.requireNonNull(failure, "failure");
        pending.entrySet().removeIf(entry -> {
            if (entry.getKey().index() < firstRemovedIndex) {
                return false;
            }
            entry.getValue().fail(failure);
            return true;
        });
    }

    synchronized void failAll(RuntimeException failure) {
        Objects.requireNonNull(failure, "failure");
        for (PendingCommand pendingCommand : pending.values()) {
            pendingCommand.fail(failure);
        }
        pending.clear();
    }

    synchronized int size() {
        return pending.size();
    }

    private synchronized void timeout(LogPosition position, PendingCommand expected) {
        if (pending.remove(position, expected)) {
            expected.timeout();
        }
    }

    private record LogPosition(long index, long term) {
    }

    private static final class PendingCommand {

        private final LogEntry entry;
        private final CompletableFuture<LogEntry> completion;
        private ElectionTimer.ScheduledTask timeoutTask;

        private PendingCommand(LogEntry entry, CompletableFuture<LogEntry> completion) {
            this.entry = entry;
            this.completion = completion;
        }

        private void complete(LogEntry appliedEntry) {
            cancelTimeout();
            completion.complete(appliedEntry);
        }

        private void timeout() {
            cancelTimeout();
            completion.completeExceptionally(new CommitTimeoutException(entry.index(), entry.term()));
        }

        private void fail(RuntimeException failure) {
            cancelTimeout();
            completion.completeExceptionally(failure);
        }

        private void cancelTimeout() {
            if (timeoutTask != null) {
                timeoutTask.cancel();
            }
        }
    }

}
