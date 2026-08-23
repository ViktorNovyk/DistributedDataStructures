package com.example.ds.raft.core;

import com.example.ds.raft.rpc.AppendEntriesRequest;
import com.example.ds.raft.rpc.AppendEntriesResponse;
import com.example.ds.raft.rpc.RequestVoteRequest;
import com.example.ds.raft.rpc.RequestVoteResponse;
import com.example.ds.raft.transport.RaftTransport;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.ReentrantLock;

/** Coordinates lock-confined transitions with post-lock external effects. */
public final class RaftNode
        implements RaftRpcHandler, RaftCommandService, RaftStatusQuery, RaftLifecycle, ElectionDriver.Port, ReplicationManager.Port {

    private final ReentrantLock stateLock = new ReentrantLock();
    private final RaftState state;
    private final RaftStateMachine stateMachine;
    private final ElectionDriver electionDriver;
    private final ReplicationManager replicationManager;
    private final PendingCommandRegistry pendingCommands;
    private boolean running;

    public RaftNode(
            RaftClusterConfig clusterConfig,
            RaftTransport transport,
            ElectionTimer electionTimer,
            ElectionTimer.Scheduler replicationScheduler,
            Duration heartbeatInterval,
            Duration clientCommitTimeout) {
        state = new RaftState(clusterConfig.nodeId(), clusterConfig.memberIds());
        stateMachine = new RaftStateMachine(clusterConfig);
        Objects.requireNonNull(transport, "transport");
        Objects.requireNonNull(electionTimer, "electionTimer");
        Objects.requireNonNull(replicationScheduler, "replicationScheduler");
        pendingCommands = new PendingCommandRegistry(clientCommitTimeout, replicationScheduler);
        electionDriver = new ElectionDriver(electionTimer, transport, this);
        replicationManager = new ReplicationManager(
                clusterConfig.peerIds(), this, transport, heartbeatInterval, replicationScheduler);
    }

    @Override
    public void start() {
        List<RaftEffect> effects;
        stateLock.lock();
        try {
            if (running) {
                return;
            }
            running = true;
            state.incrementElectionGeneration();
            effects = List.of(new RaftEffect.ResetElectionDeadline(state.electionGeneration()));
        } finally {
            stateLock.unlock();
        }
        execute(effects);
    }

    @Override
    public void stop() {
        List<RaftEffect> effects;
        stateLock.lock();
        try {
            running = false;
            state.incrementElectionGeneration();
            effects = List.of(
                    new RaftEffect.CancelElectionDeadline(),
                    new RaftEffect.FailPendingCommands(null),
                    new RaftEffect.StopReplication());
        } finally {
            stateLock.unlock();
        }
        execute(effects);
    }

    @Override
    public boolean isRunning() {
        stateLock.lock();
        try {
            return running;
        } finally {
            stateLock.unlock();
        }
    }

    @Override
    public RequestVoteResponse handleRequestVote(RequestVoteRequest request) {
        Objects.requireNonNull(request, "request");
        Transition<RequestVoteResponse> transition;
        stateLock.lock();
        try {
            transition = stateMachine.onRequestVote(state, request);
        } finally {
            stateLock.unlock();
        }
        execute(transition.effects());
        return transition.result();
    }

    @Override
    public AppendEntriesResponse handleAppendEntries(AppendEntriesRequest request) {
        Objects.requireNonNull(request, "request");
        Transition<AppendEntriesResponse> transition;
        stateLock.lock();
        try {
            transition = stateMachine.onAppendEntries(state, request);
        } finally {
            stateLock.unlock();
        }
        execute(transition.effects());
        return transition.result();
    }

    @Override
    public RaftSnapshot snapshot() {
        stateLock.lock();
        try {
            return stateMachine.snapshot(state);
        } finally {
            stateLock.unlock();
        }
    }

    @Override
    public void onElectionDeadline(long generation) {
        Transition<Void> transition;
        stateLock.lock();
        try {
            if (!running) {
                return;
            }
            transition = stateMachine.onElectionDeadline(state, generation);
        } finally {
            stateLock.unlock();
        }
        execute(transition.effects());
    }

    @Override
    public void handleVoteResponse(
            String memberId, long electionTerm, long generation, RequestVoteResponse response) {
        Transition<Void> transition;
        stateLock.lock();
        try {
            transition = stateMachine.onVoteResponse(state, memberId, electionTerm, generation, response);
        } finally {
            stateLock.unlock();
        }
        execute(transition.effects());
    }

    @Override
    public CommandSubmission submitCommand(String command) {
        Transition<RaftStateMachine.AcceptedCommand> transition;
        CompletableFuture<LogEntry> completion;
        stateLock.lock();
        try {
            transition = stateMachine.onSubmitCommand(state, command);
            completion = pendingCommands.reserve(transition.result().entry());
        } finally {
            stateLock.unlock();
        }
        execute(transition.effects());
        return new CommandSubmission(transition.result().entry(), completion);
    }

    void triggerReplication() {
        replicationManager.trigger();
    }

    @Override
    public ReplicationWork buildReplicationWork(String peerId, long capturedLeadershipGeneration) {
        stateLock.lock();
        try {
            return stateMachine.buildReplicationWork(state, peerId, capturedLeadershipGeneration);
        } finally {
            stateLock.unlock();
        }
    }

    @Override
    public ReplicationResult handleReplicationResponse(
            String peerId, ReplicationWork work, AppendEntriesResponse response) {
        Transition<ReplicationResult> transition;
        stateLock.lock();
        try {
            transition = stateMachine.onReplicationResponse(state, peerId, work, response);
        } finally {
            stateLock.unlock();
        }
        execute(transition.effects());
        return transition.result();
    }

    long replicatedIndexFor(String memberId) {
        stateLock.lock();
        try {
            return stateMachine.replicatedIndexFor(state, memberId);
        } finally {
            stateLock.unlock();
        }
    }

    /**
     * Package-private fixture hook for valid role-specific test state.
     */
    void forceRoleForTest(Role role) {
        stateLock.lock();
        try {
            state.forceRoleForTest(role);
        } finally {
            stateLock.unlock();
        }
    }

    private void execute(List<RaftEffect> effects) {
        for (RaftEffect effect : effects) {
            switch (effect) {
                case RaftEffect.ResetElectionDeadline reset ->
                        electionDriver.resetElectionDeadline(reset.electionGeneration());
                case RaftEffect.CancelElectionDeadline ignored -> electionDriver.cancelElectionDeadline();
                case RaftEffect.SendVoteRequests send -> electionDriver.sendVoteRequests(send.voteRequests());
                case RaftEffect.ActivateReplication activate ->
                        replicationManager.activate(activate.leadershipGeneration());
                case RaftEffect.TriggerReplication ignored -> triggerReplication();
                case RaftEffect.ActivatePendingCommand activate -> pendingCommands.activate(activate.entry());
                case RaftEffect.CompleteAppliedCommands complete -> completeAppliedCommands(complete.entries());
                case RaftEffect.FailPendingCommands fail ->
                        pendingCommands.failAll(new NotLeaderException(fail.leaderId()));
                case RaftEffect.StopReplication ignored -> replicationManager.stop();
            }
        }
    }

    @Override
    public boolean isCurrentElectionDeadline(long generation) {
        stateLock.lock();
        try {
            return running && state.electionGeneration() == generation;
        } finally {
            stateLock.unlock();
        }
    }

    private void completeAppliedCommands(List<LogEntry> entries) {
        for (LogEntry entry : entries) {
            pendingCommands.completeApplied(entry);
        }
    }

}
