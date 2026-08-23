package com.example.ds.raft.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.ds.raft.config.RaftProperties;
import com.example.ds.raft.rpc.AppendEntriesRequest;
import com.example.ds.raft.rpc.AppendEntriesResponse;
import com.example.ds.raft.rpc.RequestVoteRequest;
import com.example.ds.raft.rpc.RequestVoteResponse;
import com.example.ds.raft.transport.RaftTransport;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class CommitAdvancerTest {

    @Test
    void aLeaderDoesNotCommitACommandReplicatedOnlyOnItself() {
        Fixture fixture = electedLeader(List.of(), 0);

        CommandSubmission submission = fixture.node().submitCommand("one");

        assertFalse(submission.completion().isDone());
        assertEquals(0, fixture.node().snapshot().commitIndex());
        assertEquals(0, fixture.node().snapshot().lastApplied());
        assertEquals(List.of(), fixture.node().snapshot().appliedCommands());
    }

    @Test
    void aCurrentTermEntryCommitsAndCompletesOnlyAfterItIsAppliedOnAMajority() {
        Fixture fixture = electedLeader(List.of(), 0);
        CommandSubmission submission = fixture.node().submitCommand("one");

        assertFalse(submission.completion().isDone());
        acknowledge(fixture.node(), "n2");

        RaftSnapshot snapshot = fixture.node().snapshot();
        assertEquals(1, snapshot.commitIndex());
        assertEquals(1, snapshot.lastApplied());
        assertEquals(List.of("one"), snapshot.appliedCommands());
        assertEquals(submission.entry(), submission.completion().join());
    }

    @Test
    void anOlderTermEntryIsNotDirectlyCommittedByAMajority() {
        Fixture fixture = electedLeader(List.of(new LogEntry(1, 1, "old")), 1);

        acknowledge(fixture.node(), "n2");

        RaftSnapshot snapshot = fixture.node().snapshot();
        assertEquals(2, snapshot.currentTerm());
        assertEquals(0, snapshot.commitIndex());
        assertEquals(0, snapshot.lastApplied());
        assertEquals(List.of(), snapshot.appliedCommands());
    }

    @Test
    void committingALaterCurrentTermEntryIndirectlyCommitsAndAppliesItsPrefixInOrder() {
        Fixture fixture = electedLeader(List.of(new LogEntry(1, 1, "old")), 1);
        CommandSubmission submission = fixture.node().submitCommand("current");

        acknowledge(fixture.node(), "n2");

        RaftSnapshot snapshot = fixture.node().snapshot();
        assertEquals(2, snapshot.commitIndex());
        assertEquals(2, snapshot.lastApplied());
        assertEquals(List.of("old", "current"), snapshot.appliedCommands());
        assertEquals(submission.entry(), submission.completion().join());
    }

    @Test
    void aPendingCommandTimesOutWithoutChangingItsUncommittedLogEntry() {
        Fixture fixture = electedLeader(List.of(), 0);
        int timeoutTask = fixture.scheduler().taskCount();
        CommandSubmission submission = fixture.node().submitCommand("one");

        fixture.scheduler().fire(timeoutTask);

        CompletionException failure = assertThrows(CompletionException.class, () -> submission.completion().join());
        CommitTimeoutException timeout = assertInstanceOf(CommitTimeoutException.class, failure.getCause());
        assertEquals(1, timeout.index());
        assertEquals(1, timeout.term());
        assertEquals(List.of(new LogEntry(1, 1, "one")), fixture.node().snapshot().log());
        assertEquals(0, fixture.node().snapshot().commitIndex());
    }

    @Test
    void aHigherTermConflictFailsThePendingCommandBeforeReplacingItsLocalEntry() {
        Fixture fixture = electedLeader(List.of(), 0);
        CommandSubmission submission = fixture.node().submitCommand("uncommitted");

        assertTrue(fixture.node().handleAppendEntries(new AppendEntriesRequest(
                2,
                "n2",
                0,
                0,
                List.of(new LogEntry(1, 2, "replacement")),
                0)).success());

        CompletionException failure = assertThrows(CompletionException.class, () -> submission.completion().join());
        assertInstanceOf(NotLeaderException.class, failure.getCause());
        RaftSnapshot snapshot = fixture.node().snapshot();
        assertEquals(Role.FOLLOWER, snapshot.role());
        assertEquals(2, snapshot.currentTerm());
        assertEquals(List.of(new LogEntry(1, 2, "replacement")), snapshot.log());
    }

    private static void acknowledge(RaftNode node, String peerId) {
        RaftSnapshot snapshot = node.snapshot();
        ReplicationWork work = node.buildReplicationWork(peerId, snapshot.leadershipGeneration());
        assertTrue(work != null);
        node.handleReplicationResponse(peerId, work, new AppendEntriesResponse(snapshot.currentTerm(), true));
    }

    private static Fixture electedLeader(List<LogEntry> existingLog, long initialTerm) {
        ManualScheduler scheduler = new ManualScheduler();
        FakeTransport transport = new FakeTransport();
        RaftProperties properties = properties();
        ElectionTimer electionTimer = new ElectionTimer(
                properties.getElectionTimeoutMin(),
                properties.getElectionTimeoutMax(),
                RandomGenerator.getDefault(),
                scheduler);
        RaftNode node = RaftNodeTestFactory.create(properties, transport, electionTimer, scheduler);
        if (!existingLog.isEmpty() || initialTerm > 0) {
            assertTrue(node.handleAppendEntries(new AppendEntriesRequest(
                    initialTerm, "n2", 0, 0, existingLog, 0)).success());
        }
        node.start();
        scheduler.fire(0);
        long electionTerm = initialTerm + 1;
        transport.voteCall("n2", 0).response().complete(new RequestVoteResponse(electionTerm, true));
        assertEquals(Role.LEADER, node.snapshot().role());
        return new Fixture(node, scheduler);
    }

    private static RaftProperties properties() {
        RaftProperties properties = new RaftProperties();
        properties.setNodeId("n1");
        properties.setMembers(Map.of(
                "n1", URI.create("http://127.0.0.1:8081"),
                "n2", URI.create("http://127.0.0.1:8082"),
                "n3", URI.create("http://127.0.0.1:8083")));
        properties.setHeartbeatInterval(Duration.ofMillis(100));
        properties.setElectionTimeoutMin(Duration.ofMillis(500));
        properties.setElectionTimeoutMax(Duration.ofMillis(900));
        properties.setClientCommitTimeout(Duration.ofSeconds(2));
        return properties;
    }

    private record Fixture(RaftNode node, ManualScheduler scheduler) {
    }

    private static final class FakeTransport implements RaftTransport {

        private final List<VoteCall> voteCalls = new ArrayList<>();

        @Override
        public CompletableFuture<RequestVoteResponse> requestVote(String memberId, RequestVoteRequest request) {
            CompletableFuture<RequestVoteResponse> response = new CompletableFuture<>();
            voteCalls.add(new VoteCall(memberId, response));
            return response;
        }

        @Override
        public CompletableFuture<AppendEntriesResponse> appendEntries(String memberId, AppendEntriesRequest request) {
            return new CompletableFuture<>();
        }

        private VoteCall voteCall(String memberId, int ordinal) {
            return voteCalls.stream().filter(call -> call.memberId().equals(memberId)).toList().get(ordinal);
        }
    }

    private record VoteCall(String memberId, CompletableFuture<RequestVoteResponse> response) {
    }

    private static final class ManualScheduler implements ElectionTimer.Scheduler {

        private final List<Runnable> tasks = new ArrayList<>();

        @Override
        public ElectionTimer.ScheduledTask schedule(Duration delay, Runnable task) {
            tasks.add(task);
            return () -> { };
        }

        private int taskCount() {
            return tasks.size();
        }

        private void fire(int index) {
            tasks.get(index).run();
        }
    }
}
