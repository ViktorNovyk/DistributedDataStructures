package com.example.ds.raft.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.ds.raft.rpc.AppendEntriesRequest;
import com.example.ds.raft.rpc.AppendEntriesResponse;
import com.example.ds.raft.rpc.RequestVoteRequest;
import com.example.ds.raft.rpc.RequestVoteResponse;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RaftStateMachineTest {

    private final RaftClusterConfig threeNodeCluster = new RaftClusterConfig("n1", Set.of("n1", "n2", "n3"));

    @Test
    void requestVoteMutatesOnlyStateAndDescribesItsDeadlineEffect() {
        RaftState state = new RaftState("n1", threeNodeCluster.memberIds());
        RaftStateMachine stateMachine = new RaftStateMachine(threeNodeCluster);

        Transition<RequestVoteResponse> transition = stateMachine.onRequestVote(
                state, new RequestVoteRequest(1, "n2", 0, 0));

        assertTrue(transition.result().voteGranted());
        assertEquals(1, state.currentTerm());
        assertEquals("n2", state.votedFor());
        assertEquals(1, transition.effects().size());
        RaftEffect.ResetElectionDeadline effect = assertInstanceOf(
                RaftEffect.ResetElectionDeadline.class, transition.effects().getFirst());
        assertEquals(state.electionGeneration(), effect.electionGeneration());
    }

    @Test
    void appendEntriesAppliesInOrderAndReturnsPendingCompletionAsAnEffect() {
        RaftState state = new RaftState("n1", threeNodeCluster.memberIds());
        RaftStateMachine stateMachine = new RaftStateMachine(threeNodeCluster);

        Transition<AppendEntriesResponse> transition = stateMachine.onAppendEntries(state, new AppendEntriesRequest(
                1,
                "n2",
                0,
                0,
                List.of(new LogEntry(1, 1, "one"), new LogEntry(2, 1, "two")),
                2));

        assertTrue(transition.result().success());
        assertEquals(List.of("one", "two"), state.appliedCommands().snapshot());
        RaftEffect.CompleteAppliedCommands effect = assertInstanceOf(
                RaftEffect.CompleteAppliedCommands.class, transition.effects().getLast());
        assertEquals(List.of(new LogEntry(1, 1, "one"), new LogEntry(2, 1, "two")), effect.entries());
    }

    @Test
    void electionAndVoteTransitionsDescribeNetworkAndLeadershipEffects() {
        RaftState state = new RaftState("n1", threeNodeCluster.memberIds());
        RaftStateMachine stateMachine = new RaftStateMachine(threeNodeCluster);

        Transition<Void> election = stateMachine.onElectionDeadline(state, 0);

        assertEquals(Role.CANDIDATE, state.role());
        RaftEffect.SendVoteRequests requests = assertInstanceOf(
                RaftEffect.SendVoteRequests.class, election.effects().getLast());
        assertEquals(2, requests.voteRequests().size());

        Transition<Void> vote = stateMachine.onVoteResponse(
                state, "n2", 1, state.electionGeneration(), new RequestVoteResponse(1, true));

        assertEquals(Role.LEADER, state.role());
        assertTrue(vote.effects().stream().anyMatch(RaftEffect.CancelElectionDeadline.class::isInstance));
        assertTrue(vote.effects().stream().anyMatch(RaftEffect.ActivateReplication.class::isInstance));
    }

    @Test
    void leaderStepDownStopsReplicationForHigherAndSameTermLeaderEvidence() {
        RaftStateMachine stateMachine = new RaftStateMachine(threeNodeCluster);

        RaftState higherTermLeader = leaderState();
        Transition<Void> higherTerm = stateMachine.onVoteResponse(
                higherTermLeader, "n2", 1, 0, new RequestVoteResponse(2, false));

        assertEquals(Role.FOLLOWER, higherTermLeader.role());
        assertTrue(higherTerm.effects().stream().anyMatch(RaftEffect.FailPendingCommands.class::isInstance));
        assertTrue(higherTerm.effects().stream().anyMatch(RaftEffect.StopReplication.class::isInstance));

        RaftState sameTermLeader = leaderState();
        Transition<AppendEntriesResponse> sameTerm = stateMachine.onAppendEntries(
                sameTermLeader, new AppendEntriesRequest(1, "n2", 0, 0, List.of(), 0));

        assertTrue(sameTerm.result().success());
        assertEquals(Role.FOLLOWER, sameTermLeader.role());
        assertTrue(sameTerm.effects().stream().anyMatch(RaftEffect.FailPendingCommands.class::isInstance));
        assertTrue(sameTerm.effects().stream().anyMatch(RaftEffect.StopReplication.class::isInstance));
    }

    @Test
    void replicationAcknowledgementUsesCurrentTermCommitmentAndCompletesAppliedEntries() {
        RaftState state = new RaftState("n1", threeNodeCluster.memberIds());
        RaftStateMachine stateMachine = new RaftStateMachine(threeNodeCluster);
        state.beginElection();
        state.becomeLeader();
        state.log().append(new LogEntry(1, 1, "one"));

        ReplicationWork work = stateMachine.buildReplicationWork(state, "n2", state.leadershipGeneration());
        Transition<ReplicationResult> transition = stateMachine.onReplicationResponse(
                state, "n2", work, new AppendEntriesResponse(1, true));

        assertEquals(ReplicationResult.RETRY_LATER, transition.result());
        assertEquals(1, state.commitIndex());
        assertEquals(1, state.lastApplied());
        assertTrue(transition.effects().stream().anyMatch(RaftEffect.CompleteAppliedCommands.class::isInstance));
    }

    @Test
    void singleNodeCommandIsAppliedBeforeItsPostLockCompletionEffect() {
        RaftClusterConfig singleton = new RaftClusterConfig("n1", Set.of("n1"));
        RaftState state = new RaftState("n1", singleton.memberIds());
        RaftStateMachine stateMachine = new RaftStateMachine(singleton);
        state.beginElection();
        state.becomeLeader();

        Transition<RaftStateMachine.AcceptedCommand> transition = stateMachine.onSubmitCommand(state, "one");

        assertEquals(new LogEntry(1, 1, "one"), transition.result().entry());
        assertEquals(List.of("one"), state.appliedCommands().snapshot());
        assertTrue(transition.effects().stream().anyMatch(RaftEffect.ActivatePendingCommand.class::isInstance));
        assertTrue(transition.effects().stream().anyMatch(RaftEffect.CompleteAppliedCommands.class::isInstance));
        assertFalse(transition.effects().isEmpty());
    }

    private RaftState leaderState() {
        RaftState state = new RaftState("n1", threeNodeCluster.memberIds());
        state.beginElection();
        state.becomeLeader();
        return state;
    }
}
