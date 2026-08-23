package com.example.ds.raft.core;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.random.RandomGenerator;

/**
 * Owns one randomized election deadline. Replacing a deadline cancels the old
 * task; the caller's generation check remains the final stale-callback guard.
 */
public final class ElectionTimer {

    private final Duration minimumTimeout;
    private final Duration maximumTimeout;
    private final RandomGenerator random;
    private final Scheduler scheduler;
    private ScheduledTask scheduledTask;

    public ElectionTimer(
            Duration minimumTimeout, Duration maximumTimeout, RandomGenerator random, Scheduler scheduler) {
        minimumTimeout = requirePositive(minimumTimeout, "minimumTimeout");
        maximumTimeout = requirePositive(maximumTimeout, "maximumTimeout");
        if (minimumTimeout.compareTo(maximumTimeout) > 0) {
            throw new IllegalArgumentException("minimumTimeout must not exceed maximumTimeout");
        }
        this.minimumTimeout = minimumTimeout;
        this.maximumTimeout = maximumTimeout;
        this.random = Objects.requireNonNull(random, "random");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    /** Replaces the current deadline and returns the sampled delay for diagnostics and tests. */
    public Duration reset(long generation, DeadlineListener listener) {
        Objects.requireNonNull(listener, "listener");
        cancel();
        Duration delay = randomDelay();
        scheduledTask = scheduler.schedule(delay, () -> listener.onDeadline(generation));
        return delay;
    }

    public void cancel() {
        if (scheduledTask != null) {
            scheduledTask.cancel();
            scheduledTask = null;
        }
    }

    private Duration randomDelay() {
        long minimumNanos = minimumTimeout.toNanos();
        long maximumNanos = maximumTimeout.toNanos();
        if (minimumNanos == maximumNanos) {
            return minimumTimeout;
        }
        return Duration.ofNanos(random.nextLong(minimumNanos, Math.addExact(maximumNanos, 1)));
    }

    private static Duration requirePositive(Duration duration, String name) {
        if (duration == null || duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return duration;
    }

    @FunctionalInterface
    public interface DeadlineListener {
        void onDeadline(long generation);
    }

    public interface Scheduler {
        ScheduledTask schedule(Duration delay, Runnable task);

        static Scheduler from(ScheduledExecutorService executor) {
            Objects.requireNonNull(executor, "executor");
            return (delay, task) -> {
                var future = executor.schedule(task, delay.toNanos(), TimeUnit.NANOSECONDS);
                return () -> future.cancel(false);
            };
        }
    }

    @FunctionalInterface
    public interface ScheduledTask {
        void cancel();
    }
}
