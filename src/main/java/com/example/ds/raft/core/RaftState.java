package com.example.ds.raft.core;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Mutable Raft protocol state confined to {@link RaftNode}'s state lock.
 * This class is intentionally non-thread-safe.
 */
final class RaftState {

    private final String nodeId;
    private final Set<String> peerIds;
    private final RaftLog log = new RaftLog();
    private final AppliedCommandStore appliedCommands = new AppliedCommandStore();

    private long currentTerm;
    private String votedFor;
    private long commitIndex;
    private long lastApplied;
    private long electionGeneration;
    private long leadershipGeneration;
    private RoleState roleState = new FollowerState(null);

    RaftState(String nodeId, Set<String> memberIds) {
        this.nodeId = requireMemberId(nodeId, "nodeId");
        Objects.requireNonNull(memberIds, "memberIds");
        if (!memberIds.contains(nodeId)) {
            throw new IllegalArgumentException("nodeId must be a configured member");
        }
        Set<String> peers = new LinkedHashSet<>(memberIds);
        peers.remove(nodeId);
        peerIds = Set.copyOf(peers);
    }

    long currentTerm() {
        return currentTerm;
    }

    String votedFor() {
        return votedFor;
    }

    long commitIndex() {
        return commitIndex;
    }

    long lastApplied() {
        return lastApplied;
    }

    long electionGeneration() {
        return electionGeneration;
    }

    long leadershipGeneration() {
        return leadershipGeneration;
    }

    Role role() {
        return roleState.role();
    }

    String leaderId() {
        return roleState.leaderId();
    }

    RaftLog log() {
        return log;
    }

    AppliedCommandStore appliedCommands() {
        return appliedCommands;
    }

    int grantedVoteCount() {
        return candidateState().grantedVotes().size();
    }

    boolean grantCandidateVote(String memberId) {
        return candidateState().grantedVotes().add(requireMemberId(memberId, "memberId"));
    }

    boolean isLeader() {
        return roleState instanceof LeaderState;
    }

    boolean isCandidate() {
        return roleState instanceof CandidateState;
    }

    boolean isFollower() {
        return roleState instanceof FollowerState;
    }

    boolean hasPeer(String peerId) {
        return leaderState().progress().containsKey(peerId);
    }

    long nextIndex(String peerId) {
        return leaderState().progressFor(peerId).nextIndex();
    }

    long matchIndex(String peerId) {
        return leaderState().progressFor(peerId).matchIndex();
    }

    void decrementNextIndex(String peerId) {
        ReplicationProgress progress = leaderState().progressFor(peerId);
        leaderState().put(peerId, new ReplicationProgress(Math.max(1, progress.nextIndex() - 1), progress.matchIndex()));
    }

    void acknowledge(String peerId, long acknowledgedIndex) {
        ReplicationProgress progress = leaderState().progressFor(peerId);
        long updatedMatchIndex = Math.max(progress.matchIndex(), acknowledgedIndex);
        leaderState().put(peerId, new ReplicationProgress(updatedMatchIndex + 1, updatedMatchIndex));
    }

    Map<String, Long> nextIndexSnapshot() {
        return isLeader() ? leaderState().nextIndexSnapshot() : Map.of();
    }

    Map<String, Long> matchIndexSnapshot() {
        return isLeader() ? leaderState().matchIndexSnapshot() : Map.of();
    }

    void observeHigherTerm(long newTerm) {
        if (newTerm <= currentTerm) {
            throw new IllegalArgumentException("new term must be greater than current term");
        }
        currentTerm = newTerm;
        votedFor = null;
        roleState = new FollowerState(null);
        leadershipGeneration++;
    }

    boolean becomeFollower(String newLeaderId) {
        boolean wasLeader = isLeader();
        if (!isFollower()) {
            leadershipGeneration++;
        }
        roleState = new FollowerState(newLeaderId);
        return wasLeader;
    }

    void recordLeader(String newLeaderId) {
        roleState = new FollowerState(requireMemberId(newLeaderId, "leaderId"));
    }

    void beginElection() {
        currentTerm++;
        votedFor = nodeId;
        roleState = new CandidateState(nodeId);
    }

    long becomeLeader() {
        roleState = new LeaderState(nodeId, peerIds, log.lastIndex() + 1);
        leadershipGeneration++;
        electionGeneration++;
        return leadershipGeneration;
    }

    void grantVote(String candidateId) {
        votedFor = requireMemberId(candidateId, "candidateId");
    }

    void incrementElectionGeneration() {
        electionGeneration++;
    }

    void advanceCommitIndex(long newCommitIndex) {
        if (newCommitIndex < commitIndex || newCommitIndex > log.lastIndex()) {
            throw new IllegalArgumentException("commit index must advance within the log");
        }
        commitIndex = newCommitIndex;
    }

    LogEntry advanceAppliedIndex() {
        if (lastApplied >= commitIndex) {
            throw new IllegalStateException("cannot apply beyond commit index");
        }
        lastApplied++;
        return log.entryAt(lastApplied);
    }

    RaftSnapshot snapshot() {
        return new RaftSnapshot(
                nodeId,
                role(),
                currentTerm,
                votedFor,
                leaderId(),
                commitIndex,
                lastApplied,
                log.snapshot(),
                appliedCommands.snapshot(),
                electionGeneration,
                leadershipGeneration,
                nextIndexSnapshot(),
                matchIndexSnapshot());
    }

    void assertInvariants() {
        long lastLogIndex = log.lastIndex();
        if (currentTerm < 0
                || commitIndex < 0
                || lastApplied < 0
                || lastApplied > commitIndex
                || commitIndex > lastLogIndex) {
            throw new IllegalStateException("Raft state invariants are violated");
        }
        if (appliedCommands.size() != lastApplied) {
            throw new IllegalStateException("applied command projection does not match lastApplied");
        }
        for (long index = 1; index <= lastApplied; index++) {
            if (!appliedCommands.commandAt(index).equals(log.entryAt(index).command())) {
                throw new IllegalStateException("applied command projection is out of log order");
            }
        }
        String currentLeaderId = leaderId();
        if (currentLeaderId != null && !currentLeaderId.equals(nodeId) && !peerIds.contains(currentLeaderId)) {
            throw new IllegalStateException("leader must be a configured member");
        }
        if (isLeader()) {
            if (!nodeId.equals(currentLeaderId)) {
                throw new IllegalStateException("leader must identify itself as leader");
            }
            LeaderState leaderState = leaderState();
            if (!leaderState.progress().keySet().equals(peerIds)) {
                throw new IllegalStateException("leader replication state must contain every peer exactly once");
            }
            for (ReplicationProgress progress : leaderState.progress().values()) {
                if (progress.nextIndex() < 1
                        || progress.nextIndex() > lastLogIndex + 1
                        || progress.matchIndex() < 0
                        || progress.matchIndex() > lastLogIndex
                        || progress.matchIndex() >= progress.nextIndex()) {
                    throw new IllegalStateException("leader replication indices are inconsistent");
                }
            }
        }
        if (isCandidate() && !nodeId.equals(votedFor)) {
            throw new IllegalStateException("candidate must retain its self-vote");
        }
    }

    void forceRoleForTest(Role role) {
        switch (Objects.requireNonNull(role, "role")) {
            case FOLLOWER -> roleState = new FollowerState(null);
            case CANDIDATE -> {
                votedFor = nodeId;
                roleState = new CandidateState(nodeId);
            }
            case LEADER -> roleState = new LeaderState(nodeId, peerIds, log.lastIndex() + 1);
        }
        assertInvariants();
    }

    private CandidateState candidateState() {
        if (!(roleState instanceof CandidateState candidateState)) {
            throw new IllegalStateException("only a candidate has granted votes");
        }
        return candidateState;
    }

    private LeaderState leaderState() {
        if (!(roleState instanceof LeaderState leaderState)) {
            throw new IllegalStateException("only a leader has replication progress");
        }
        return leaderState;
    }

    private static String requireMemberId(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private sealed interface RoleState permits FollowerState, CandidateState, LeaderState {
        Role role();

        String leaderId();
    }

    private record FollowerState(String leaderId) implements RoleState {
        @Override
        public Role role() {
            return Role.FOLLOWER;
        }
    }

    private static final class CandidateState implements RoleState {

        private final Set<String> grantedVotes = new LinkedHashSet<>();

        CandidateState(String nodeId) {
            grantedVotes.add(nodeId);
        }

        @Override
        public Role role() {
            return Role.CANDIDATE;
        }

        @Override
        public String leaderId() {
            return null;
        }

        Set<String> grantedVotes() {
            return grantedVotes;
        }
    }

    private static final class LeaderState implements RoleState {

        private final String leaderId;
        private final Map<String, ReplicationProgress> progress;

        LeaderState(String leaderId, Set<String> peerIds, long nextIndex) {
            this.leaderId = leaderId;
            progress = new LinkedHashMap<>();
            for (String peerId : peerIds) {
                progress.put(peerId, new ReplicationProgress(nextIndex, 0));
            }
        }

        @Override
        public Role role() {
            return Role.LEADER;
        }

        @Override
        public String leaderId() {
            return leaderId;
        }

        Map<String, ReplicationProgress> progress() {
            return progress;
        }

        ReplicationProgress progressFor(String peerId) {
            ReplicationProgress replicationProgress = progress.get(peerId);
            if (replicationProgress == null) {
                throw new IllegalArgumentException("member is not a configured peer: " + peerId);
            }
            return replicationProgress;
        }

        void put(String peerId, ReplicationProgress replicationProgress) {
            if (!progress.containsKey(peerId)) {
                throw new IllegalArgumentException("member is not a configured peer: " + peerId);
            }
            progress.put(peerId, replicationProgress);
        }

        Map<String, Long> nextIndexSnapshot() {
            Map<String, Long> result = new LinkedHashMap<>();
            progress.forEach((peerId, replicationProgress) -> result.put(peerId, replicationProgress.nextIndex()));
            return result;
        }

        Map<String, Long> matchIndexSnapshot() {
            Map<String, Long> result = new LinkedHashMap<>();
            progress.forEach((peerId, replicationProgress) -> result.put(peerId, replicationProgress.matchIndex()));
            return result;
        }
    }

    private record ReplicationProgress(long nextIndex, long matchIndex) {
    }
}
