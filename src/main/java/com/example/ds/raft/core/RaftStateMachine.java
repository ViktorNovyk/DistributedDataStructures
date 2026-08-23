package com.example.ds.raft.core;

import com.example.ds.raft.rpc.AppendEntriesRequest;
import com.example.ds.raft.rpc.AppendEntriesResponse;
import com.example.ds.raft.rpc.RequestVoteRequest;
import com.example.ds.raft.rpc.RequestVoteResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Lock-free Raft protocol decisions. Callers confine the supplied state to the
 * node state lock and execute returned effects after releasing that lock.
 */
final class RaftStateMachine {

    private final RaftClusterConfig clusterConfig;

    RaftStateMachine(RaftClusterConfig clusterConfig) {
        this.clusterConfig = Objects.requireNonNull(clusterConfig, "clusterConfig");
    }

    Transition<RequestVoteResponse> onRequestVote(RaftState state, RequestVoteRequest request) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(request, "request");
        List<RaftEffect> effects = new ArrayList<>();
        boolean leaderSteppedDown = observeHigherTerm(state, request.term(), effects);
        if (request.term() < state.currentTerm()) {
            return transition(new RequestVoteResponse(state.currentTerm(), false), effects, state);
        }
        if (!clusterConfig.memberIds().contains(request.candidateId())) {
            resetAfterLeaderStepDown(state, leaderSteppedDown, effects);
            return transition(new RequestVoteResponse(state.currentTerm(), false), effects, state);
        }
        boolean canVote = state.votedFor() == null || state.votedFor().equals(request.candidateId());
        boolean upToDate = state.log().isAtLeastAsUpToDateAs(request.lastLogIndex(), request.lastLogTerm());
        if (!canVote || !upToDate) {
            resetAfterLeaderStepDown(state, leaderSteppedDown, effects);
            return transition(new RequestVoteResponse(state.currentTerm(), false), effects, state);
        }
        state.grantVote(request.candidateId());
        resetElectionDeadline(state, effects);
        return transition(new RequestVoteResponse(state.currentTerm(), true), effects, state);
    }

    Transition<AppendEntriesResponse> onAppendEntries(RaftState state, AppendEntriesRequest request) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(request, "request");
        List<RaftEffect> effects = new ArrayList<>();
        boolean leaderSteppedDown = observeHigherTerm(state, request.term(), effects);
        if (request.term() < state.currentTerm()) {
            return transition(new AppendEntriesResponse(state.currentTerm(), false), effects, state);
        }
        if (!clusterConfig.memberIds().contains(request.leaderId())) {
            resetAfterLeaderStepDown(state, leaderSteppedDown, effects);
            return transition(new AppendEntriesResponse(state.currentTerm(), false), effects, state);
        }
        if (!state.isFollower() && state.becomeFollower(request.leaderId())) {
            effects.add(new RaftEffect.FailPendingCommands(request.leaderId()));
            effects.add(new RaftEffect.StopReplication());
        }
        state.recordLeader(request.leaderId());
        resetElectionDeadline(state, effects);
        if (!state.log().matches(request.prevLogIndex(), request.prevLogTerm())
                || wouldOverwriteCommittedEntry(state, request.entries())) {
            return transition(new AppendEntriesResponse(state.currentTerm(), false), effects, state);
        }
        RaftLog.AppendResult appendResult = state.log().appendFromLeader(
                request.prevLogIndex(), request.prevLogTerm(), request.entries());
        if (!appendResult.predecessorMatches()) {
            throw new IllegalStateException("matching predecessor changed while holding the state lock");
        }
        addAppliedEffects(advanceFollowerCommitIndex(state, request.leaderCommit()), effects);
        return transition(new AppendEntriesResponse(state.currentTerm(), true), effects, state);
    }

    Transition<Void> onElectionDeadline(RaftState state, long electionGeneration) {
        Objects.requireNonNull(state, "state");
        if (electionGeneration != state.electionGeneration() || state.isLeader()) {
            return transition(null, List.of(), state);
        }
        List<RaftEffect> effects = new ArrayList<>();
        state.beginElection();
        resetElectionDeadline(state, effects);
        if (state.grantedVoteCount() >= clusterConfig.quorumSize()) {
            long leadershipGeneration = state.becomeLeader();
            effects.add(new RaftEffect.CancelElectionDeadline());
            effects.add(new RaftEffect.ActivateReplication(leadershipGeneration));
            return transition(null, effects, state);
        }
        RequestVoteRequest request = new RequestVoteRequest(
                state.currentTerm(), clusterConfig.nodeId(), state.log().lastIndex(), state.log().lastTerm());
        List<RaftEffect.VoteWork> work = clusterConfig.peerIds().stream()
                .map(peerId -> new RaftEffect.VoteWork(peerId, request, state.electionGeneration()))
                .toList();
        effects.add(new RaftEffect.SendVoteRequests(work));
        return transition(null, effects, state);
    }

    Transition<Void> onVoteResponse(
            RaftState state, String memberId, long electionTerm, long electionGeneration, RequestVoteResponse response) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(response, "response");
        List<RaftEffect> effects = new ArrayList<>();
        if (response.term() > state.currentTerm()) {
            observeHigherTerm(state, response.term(), effects);
            resetElectionDeadline(state, effects);
            return transition(null, effects, state);
        }
        if (!state.isCandidate()
                || state.currentTerm() != electionTerm
                || state.electionGeneration() != electionGeneration
                || response.term() != electionTerm
                || !response.voteGranted()
                || !clusterConfig.memberIds().contains(memberId)
                || !state.grantCandidateVote(memberId)) {
            return transition(null, effects, state);
        }
        if (state.grantedVoteCount() >= clusterConfig.quorumSize()) {
            long leadershipGeneration = state.becomeLeader();
            effects.add(new RaftEffect.CancelElectionDeadline());
            effects.add(new RaftEffect.ActivateReplication(leadershipGeneration));
        }
        return transition(null, effects, state);
    }

    Transition<AcceptedCommand> onSubmitCommand(RaftState state, String command) {
        Objects.requireNonNull(state, "state");
        if (command == null || command.isBlank()) {
            throw new IllegalArgumentException("command must not be blank");
        }
        if (!state.isLeader()) {
            throw new NotLeaderException(state.leaderId());
        }
        LogEntry entry = new LogEntry(state.log().lastIndex() + 1, state.currentTerm(), command);
        state.log().append(entry);
        List<RaftEffect> effects = new ArrayList<>();
        effects.add(new RaftEffect.ActivatePendingCommand(entry));
        addAppliedEffects(advanceLeaderCommitIndex(state), effects);
        effects.add(new RaftEffect.TriggerReplication());
        return transition(new AcceptedCommand(entry), effects, state);
    }

    ReplicationWork buildReplicationWork(
            RaftState state, String peerId, long capturedLeadershipGeneration) {
        Objects.requireNonNull(state, "state");
        if (!state.isLeader()
                || state.leadershipGeneration() != capturedLeadershipGeneration
                || !state.hasPeer(peerId)) {
            return null;
        }
        long peerNextIndex = state.nextIndex(peerId);
        long previousIndex = peerNextIndex - 1;
        List<LogEntry> entries = state.log().entriesFrom(peerNextIndex);
        AppendEntriesRequest request = new AppendEntriesRequest(
                state.currentTerm(),
                clusterConfig.nodeId(),
                previousIndex,
                state.log().termAt(previousIndex),
                entries,
                state.commitIndex());
        return new ReplicationWork(request, capturedLeadershipGeneration, peerNextIndex, state.log().lastIndex());
    }

    Transition<ReplicationResult> onReplicationResponse(
            RaftState state, String peerId, ReplicationWork work, AppendEntriesResponse response) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(work, "work");
        Objects.requireNonNull(response, "response");
        List<RaftEffect> effects = new ArrayList<>();
        if (response.term() > state.currentTerm()) {
            observeHigherTerm(state, response.term(), effects);
            resetElectionDeadline(state, effects);
            return transition(ReplicationResult.IGNORE, effects, state);
        }
        if (!state.isLeader()
                || state.currentTerm() != work.request().term()
                || state.leadershipGeneration() != work.leadershipGeneration()
                || !state.hasPeer(peerId)) {
            return transition(ReplicationResult.IGNORE, effects, state);
        }
        if (response.term() != state.currentTerm()) {
            return transition(ReplicationResult.RETRY_LATER, effects, state);
        }
        if (!response.success()) {
            state.decrementNextIndex(peerId);
            return transition(ReplicationResult.RETRY_NOW, effects, state);
        }
        state.acknowledge(peerId, work.acknowledgedIndex());
        addAppliedEffects(advanceLeaderCommitIndex(state), effects);
        return transition(ReplicationResult.RETRY_LATER, effects, state);
    }

    long replicatedIndexFor(RaftState state, String memberId) {
        if (!state.isLeader()) {
            throw new IllegalStateException("only a leader has replication positions");
        }
        if (clusterConfig.nodeId().equals(memberId)) {
            return state.log().lastIndex();
        }
        if (!state.hasPeer(memberId)) {
            throw new IllegalArgumentException("member is not a configured peer: " + memberId);
        }
        return state.matchIndex(memberId);
    }

    RaftSnapshot snapshot(RaftState state) {
        return state.snapshot();
    }

    private static boolean observeHigherTerm(RaftState state, long observedTerm, List<RaftEffect> effects) {
        if (observedTerm <= state.currentTerm()) {
            return false;
        }
        boolean wasLeader = state.isLeader();
        state.observeHigherTerm(observedTerm);
        if (wasLeader) {
            effects.add(new RaftEffect.FailPendingCommands(null));
            effects.add(new RaftEffect.StopReplication());
        }
        return wasLeader;
    }

    private static void resetAfterLeaderStepDown(
            RaftState state, boolean leaderSteppedDown, List<RaftEffect> effects) {
        if (leaderSteppedDown) {
            resetElectionDeadline(state, effects);
        }
    }

    private static void resetElectionDeadline(RaftState state, List<RaftEffect> effects) {
        state.incrementElectionGeneration();
        effects.add(new RaftEffect.ResetElectionDeadline(state.electionGeneration()));
    }

    private static boolean wouldOverwriteCommittedEntry(RaftState state, List<LogEntry> incomingEntries) {
        for (LogEntry incomingEntry : incomingEntries) {
            if (incomingEntry.index() > state.log().lastIndex()) {
                return false;
            }
            LogEntry localEntry = state.log().entryAt(incomingEntry.index());
            if (localEntry.term() == incomingEntry.term()) {
                if (!localEntry.command().equals(incomingEntry.command())) {
                    return true;
                }
                continue;
            }
            return incomingEntry.index() <= state.commitIndex();
        }
        return false;
    }

    private static List<LogEntry> advanceFollowerCommitIndex(RaftState state, long leaderCommit) {
        long newCommitIndex = Math.min(leaderCommit, state.log().lastIndex());
        if (newCommitIndex <= state.commitIndex()) {
            return List.of();
        }
        state.advanceCommitIndex(newCommitIndex);
        return applyCommittedEntries(state);
    }

    private List<LogEntry> advanceLeaderCommitIndex(RaftState state) {
        for (long candidateIndex = state.log().lastIndex(); candidateIndex > state.commitIndex(); candidateIndex--) {
            if (state.log().entryAt(candidateIndex).term() != state.currentTerm()) {
                continue;
            }
            long replicaCount = 1;
            for (long peerMatchIndex : state.matchIndexSnapshot().values()) {
                if (peerMatchIndex >= candidateIndex) {
                    replicaCount++;
                }
            }
            if (replicaCount >= clusterConfig.quorumSize()) {
                state.advanceCommitIndex(candidateIndex);
                return applyCommittedEntries(state);
            }
        }
        return List.of();
    }

    private static List<LogEntry> applyCommittedEntries(RaftState state) {
        List<LogEntry> applied = new ArrayList<>();
        while (state.lastApplied() < state.commitIndex()) {
            LogEntry entry = state.advanceAppliedIndex();
            state.appliedCommands().apply(entry);
            applied.add(entry);
        }
        return applied;
    }

    private static void addAppliedEffects(List<LogEntry> entries, List<RaftEffect> effects) {
        if (!entries.isEmpty()) {
            effects.add(new RaftEffect.CompleteAppliedCommands(entries));
        }
    }

    private static <R> Transition<R> transition(R result, List<RaftEffect> effects, RaftState state) {
        state.assertInvariants();
        return new Transition<>(result, effects);
    }

    record AcceptedCommand(LogEntry entry) {
    }
}
