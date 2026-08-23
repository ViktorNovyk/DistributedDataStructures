package com.example.ds.raft.core;

import com.example.ds.raft.rpc.AppendEntriesResponse;
import com.example.ds.raft.transport.RaftTransport;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Serializes AppendEntries delivery for one follower. The port owns the Raft
 * state boundary; this worker never calls it while holding its monitor.
 */
final class FollowerReplicator {

    private final String peerId;
    private final ReplicationManager.Port port;
    private final RaftTransport transport;
    private final Duration retryDelay;
    private final ElectionTimer.Scheduler scheduler;

    private boolean active;
    private boolean inFlight;
    private boolean retryScheduled;
    private boolean sendRequested;
    private long leadershipGeneration;
    private long replicatorGeneration;
    private long nextOperationId;
    private long inFlightOperationId;
    private ElectionTimer.ScheduledTask scheduledRetry;

    FollowerReplicator(
            String peerId,
            ReplicationManager.Port port,
            RaftTransport transport,
            Duration retryDelay,
            ElectionTimer.Scheduler scheduler) {
        this.peerId = Objects.requireNonNull(peerId, "peerId");
        this.port = Objects.requireNonNull(port, "port");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.retryDelay = Objects.requireNonNull(retryDelay, "retryDelay");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    /** Activates this peer for a new leader generation and immediately sends work. */
    void activate(long newLeadershipGeneration) {
        WorkReservation reservation;
        synchronized (this) {
            if (!active || leadershipGeneration != newLeadershipGeneration) {
                active = true;
                leadershipGeneration = newLeadershipGeneration;
                replicatorGeneration++;
                cancelScheduledRetry();
            }
            sendRequested = true;
            reservation = reserveWork();
        }
        buildAndSend(reservation);
    }

    /** Prompts a currently active peer to replicate without waiting for its next heartbeat. */
    void trigger() {
        WorkReservation reservation;
        synchronized (this) {
            if (!active) {
                return;
            }
            cancelScheduledRetry();
            sendRequested = true;
            reservation = reserveWork();
        }
        buildAndSend(reservation);
    }

    void stop() {
        synchronized (this) {
            active = false;
            sendRequested = false;
            replicatorGeneration++;
            cancelScheduledRetry();
        }
    }

    private WorkReservation reserveWork() {
        if (!active || inFlight || retryScheduled || !sendRequested) {
            return null;
        }
        inFlight = true;
        sendRequested = false;
        inFlightOperationId = ++nextOperationId;
        return new WorkReservation(inFlightOperationId, leadershipGeneration, replicatorGeneration);
    }

    private void buildAndSend(WorkReservation reservation) {
        if (reservation == null) {
            return;
        }
        ReplicationWork work = port.buildReplicationWork(peerId, reservation.leadershipGeneration());
        synchronized (this) {
            if (inFlightOperationId != reservation.operationId()) {
                return;
            }
            if (work == null) {
                inFlight = false;
                inFlightOperationId = 0;
                if (active && replicatorGeneration == reservation.replicatorGeneration()) {
                    active = false;
                    sendRequested = false;
                }
                return;
            }
        }
        send(reservation, work);
    }

    private void send(WorkReservation reservation, ReplicationWork work) {
        CompletableFuture<AppendEntriesResponse> response;
        try {
            response = Objects.requireNonNull(
                    transport.appendEntries(peerId, work.request()), "transport returned a null append future");
        } catch (RuntimeException exception) {
            handleCompletion(reservation, work, null, exception);
            return;
        }
        response.whenComplete((appendResponse, failure) -> handleCompletion(reservation, work, appendResponse, failure));
    }

    private void handleCompletion(
            WorkReservation reservation, ReplicationWork work, AppendEntriesResponse response, Throwable failure) {
        ReplicationResult result = ReplicationResult.IGNORE;
        if (failure == null && response != null) {
            result = port.handleReplicationResponse(peerId, work, response);
        }

        WorkReservation next;
        synchronized (this) {
            if (inFlightOperationId != reservation.operationId()) {
                return;
            }
            inFlight = false;
            inFlightOperationId = 0;

            if (!active) {
                return;
            }
            if (work.leadershipGeneration() != leadershipGeneration) {
                // A newer leadership generation queued work while this old RPC
                // was in flight. Its callback cannot alter peer indices, but it
                // must release the per-peer serialization gate for that work.
                next = reserveWork();
            } else if (result == ReplicationResult.RETRY_NOW) {
                sendRequested = true;
                next = reserveWork();
            } else if (result == ReplicationResult.RETRY_LATER || failure != null || response == null) {
                scheduleRetry();
                next = null;
            } else if (result == ReplicationResult.IGNORE) {
                active = false;
                next = null;
            } else {
                scheduleRetry();
                next = null;
            }
        }
        buildAndSend(next);
    }

    private void scheduleRetry() {
        if (!active || retryScheduled) {
            return;
        }
        long scheduledGeneration = replicatorGeneration;
        retryScheduled = true;
        scheduledRetry = scheduler.schedule(retryDelay, () -> onRetry(scheduledGeneration));
    }

    private void onRetry(long scheduledGeneration) {
        WorkReservation reservation;
        synchronized (this) {
            if (!active || scheduledGeneration != replicatorGeneration) {
                return;
            }
            retryScheduled = false;
            scheduledRetry = null;
            sendRequested = true;
            reservation = reserveWork();
        }
        buildAndSend(reservation);
    }

    private void cancelScheduledRetry() {
        if (scheduledRetry != null) {
            scheduledRetry.cancel();
            scheduledRetry = null;
        }
        retryScheduled = false;
    }

    private record WorkReservation(long operationId, long leadershipGeneration, long replicatorGeneration) {
    }
}
