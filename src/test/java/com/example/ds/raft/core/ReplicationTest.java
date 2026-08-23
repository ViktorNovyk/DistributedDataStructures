package com.example.ds.raft.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class ReplicationTest {

    @Test
    void leadershipInitializesEveryPeerAndCountsTheLeaderAtItsOwnLastIndex() {
        Fixture fixture = electedLeader(List.of(
                new LogEntry(1, 1, "one"), new LogEntry(2, 1, "two")));

        RaftSnapshot snapshot = fixture.node().snapshot();
        assertEquals(Role.LEADER, snapshot.role());
        assertEquals(Map.of("n2", 3L, "n3", 3L), snapshot.nextIndex());
        assertEquals(Map.of("n2", 0L, "n3", 0L), snapshot.matchIndex());
        assertEquals(2, fixture.node().replicatedIndexFor("n1"));
        assertEquals(0, fixture.node().replicatedIndexFor("n2"));
        assertFalse(snapshot.matchIndex().containsKey("n1"));

        for (AppendCall call : fixture.transport().appendCalls()) {
            assertEquals(2, call.request().prevLogIndex());
            assertEquals(1, call.request().prevLogTerm());
            assertTrue(call.request().entries().isEmpty());
        }
    }

    @Test
    void consistencyFailureBacksOffOnlyItsTargetPeerAndRetriesWithTheEarlierSuffix() {
        Fixture fixture = electedLeader(List.of(
                new LogEntry(1, 1, "one"),
                new LogEntry(2, 1, "two"),
                new LogEntry(3, 1, "three")));

        fixture.transport().appendCall("n2", 0).response().complete(new AppendEntriesResponse(1, false));

        AppendCall retry = fixture.transport().appendCall("n2", 1);
        assertEquals(2, retry.request().prevLogIndex());
        assertEquals(1, retry.request().prevLogTerm());
        assertEquals(List.of(new LogEntry(3, 1, "three")), retry.request().entries());
        assertEquals(3, fixture.node().snapshot().nextIndex().get("n2"));
        assertEquals(0, fixture.node().snapshot().matchIndex().get("n2"));
        assertEquals(4, fixture.node().snapshot().nextIndex().get("n3"));
        assertEquals(0, fixture.node().snapshot().matchIndex().get("n3"));
    }

    @Test
    void successfulAcknowledgementsOnlyMovePeerReplicationStateForward() {
        Fixture fixture = electedLeader(List.of(
                new LogEntry(1, 1, "one"), new LogEntry(2, 1, "two")));

        fixture.transport().appendCall("n2", 0).response().complete(new AppendEntriesResponse(1, true));
        assertEquals(2, fixture.node().snapshot().matchIndex().get("n2"));
        assertEquals(3, fixture.node().snapshot().nextIndex().get("n2"));

        fixture.node().triggerReplication();
        fixture.transport().appendCall("n2", 1).response().complete(new AppendEntriesResponse(1, true));

        assertEquals(2, fixture.node().snapshot().matchIndex().get("n2"));
        assertEquals(3, fixture.node().snapshot().nextIndex().get("n2"));
    }

    @Test
    void aLateEmptyFollowerCatchesUpAfterRepeatedConsistencyBackoff() {
        Fixture fixture = electedLeader(List.of(
                new LogEntry(1, 1, "one"), new LogEntry(2, 1, "two")));
        RaftNode lateFollower = RaftNodeTestFactory.create(properties());

        deliverTo(fixture.transport().appendCall("n2", 0), lateFollower);
        deliverTo(fixture.transport().appendCall("n2", 1), lateFollower);
        deliverTo(fixture.transport().appendCall("n2", 2), lateFollower);

        assertEquals(fixture.node().snapshot().log(), lateFollower.snapshot().log());
        assertEquals(2, fixture.node().snapshot().matchIndex().get("n2"));
        assertEquals(3, fixture.node().snapshot().nextIndex().get("n2"));
    }

    @Test
    void unavailableTransportIsRetriedOnTheHeartbeatSchedule() {
        Fixture fixture = electedLeader(List.of());
        AppendCall unavailable = fixture.transport().appendCall("n2", 0);
        int retryTask = fixture.scheduler().taskCount();

        unavailable.response().completeExceptionally(new IllegalStateException("peer is unavailable"));
        assertEquals(retryTask + 1, fixture.scheduler().taskCount());
        assertEquals(Duration.ofMillis(100), fixture.scheduler().delayAt(retryTask));

        fixture.scheduler().fire(retryTask);

        assertEquals(2, fixture.transport().appendCallsFor("n2").size());
    }

    @Test
    void aStaleResponseCannotMutateReplicationStateAfterAHigherTermStepDown() {
        Fixture fixture = electedLeader(List.of(new LogEntry(1, 1, "one")));
        AppendCall oldCall = fixture.transport().appendCall("n2", 0);

        fixture.node().handleRequestVote(new RequestVoteRequest(2, "n2", 1, 1));
        oldCall.response().complete(new AppendEntriesResponse(1, true));

        RaftSnapshot snapshot = fixture.node().snapshot();
        assertEquals(Role.FOLLOWER, snapshot.role());
        assertEquals(2, snapshot.currentTerm());
        assertTrue(snapshot.nextIndex().isEmpty());
        assertTrue(snapshot.matchIndex().isEmpty());
    }

    @Test
    void anOldInFlightCallbackReleasesTheSerializationGateForANewerLeaderGeneration() {
        Fixture fixture = electedLeader(List.of());
        AppendCall oldCall = fixture.transport().appendCall("n2", 0);

        assertTrue(fixture.node().handleRequestVote(new RequestVoteRequest(2, "n2", 0, 0)).voteGranted());
        int nextElection = fixture.scheduler().taskCount() - 1;
        fixture.scheduler().fire(nextElection);
        fixture.transport().voteCall("n2", 1).response().complete(new RequestVoteResponse(3, true));

        oldCall.response().complete(new AppendEntriesResponse(1, true));

        assertEquals(Role.LEADER, fixture.node().snapshot().role());
        assertEquals(3, fixture.node().snapshot().currentTerm());
        assertEquals(2, fixture.transport().appendCallsFor("n2").size());
        assertEquals(3, fixture.transport().appendCall("n2", 1).request().term());
    }

    @Test
    void aStaleCallbackWithAHigherTermStillDemotesTheCurrentLeader() {
        Fixture fixture = electedLeader(List.of());
        AppendCall oldCall = fixture.transport().appendCall("n2", 0);

        assertTrue(fixture.node().handleRequestVote(new RequestVoteRequest(2, "n2", 0, 0)).voteGranted());
        int nextElection = fixture.scheduler().taskCount() - 1;
        fixture.scheduler().fire(nextElection);
        fixture.transport().voteCall("n2", 1).response().complete(new RequestVoteResponse(3, true));
        assertEquals(Role.LEADER, fixture.node().snapshot().role());

        oldCall.response().complete(new AppendEntriesResponse(4, false));

        assertEquals(Role.FOLLOWER, fixture.node().snapshot().role());
        assertEquals(4, fixture.node().snapshot().currentTerm());
        assertTrue(fixture.node().snapshot().nextIndex().isEmpty());
        assertTrue(fixture.node().snapshot().matchIndex().isEmpty());
    }

    @Test
    void divergentFollowerSuffixIsRepairedWithoutEverTruncatingTheLeaderLog() {
        Fixture fixture = electedLeader(List.of(
                new LogEntry(1, 1, "one"), new LogEntry(2, 1, "leader-two")));
        RaftNode follower = RaftNodeTestFactory.create(properties());
        assertTrue(follower.handleAppendEntries(new AppendEntriesRequest(
                0,
                "n2",
                0,
                0,
                List.of(new LogEntry(1, 1, "one"), new LogEntry(2, 2, "old-two"), new LogEntry(3, 2, "old-three")),
                0)).success());
        List<LogEntry> leaderLog = fixture.node().snapshot().log();

        deliverTo(fixture.transport().appendCall("n2", 0), follower);
        assertEquals(leaderLog, fixture.node().snapshot().log());
        deliverTo(fixture.transport().appendCall("n2", 1), follower);

        assertEquals(leaderLog, fixture.node().snapshot().log());
        assertEquals(leaderLog, follower.snapshot().log());
    }

    private static void deliverTo(AppendCall call, RaftNode follower) {
        call.response().complete(follower.handleAppendEntries(call.request()));
    }

    private static Fixture electedLeader(List<LogEntry> entries) {
        ManualScheduler scheduler = new ManualScheduler();
        FakeTransport transport = new FakeTransport();
        RaftProperties properties = properties();
        ElectionTimer electionTimer = new ElectionTimer(
                properties.getElectionTimeoutMin(),
                properties.getElectionTimeoutMax(),
                RandomGenerator.getDefault(),
                scheduler);
        RaftNode node = RaftNodeTestFactory.create(properties, transport, electionTimer, scheduler);
        if (!entries.isEmpty()) {
            assertTrue(node.handleAppendEntries(new AppendEntriesRequest(0, "n2", 0, 0, entries, 0)).success());
        }
        node.start();
        scheduler.fire(0);
        transport.voteCall("n2", 0).response().complete(new RequestVoteResponse(1, true));
        return new Fixture(node, transport, scheduler);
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
        return properties;
    }

    private record Fixture(RaftNode node, FakeTransport transport, ManualScheduler scheduler) {
    }

    private static final class FakeTransport implements RaftTransport {

        private final List<VoteCall> voteCalls = new ArrayList<>();
        private final List<AppendCall> appendCalls = new ArrayList<>();

        @Override
        public CompletableFuture<RequestVoteResponse> requestVote(String memberId, RequestVoteRequest request) {
            CompletableFuture<RequestVoteResponse> response = new CompletableFuture<>();
            voteCalls.add(new VoteCall(memberId, response));
            return response;
        }

        @Override
        public CompletableFuture<AppendEntriesResponse> appendEntries(String memberId, AppendEntriesRequest request) {
            CompletableFuture<AppendEntriesResponse> response = new CompletableFuture<>();
            appendCalls.add(new AppendCall(memberId, request, response));
            return response;
        }

        VoteCall voteCall(String memberId, int ordinal) {
            return voteCalls.stream().filter(call -> call.memberId().equals(memberId)).toList().get(ordinal);
        }

        AppendCall appendCall(String memberId, int ordinal) {
            return appendCallsFor(memberId).get(ordinal);
        }

        List<AppendCall> appendCalls() {
            return List.copyOf(appendCalls);
        }

        List<AppendCall> appendCallsFor(String memberId) {
            return appendCalls.stream().filter(call -> call.memberId().equals(memberId)).toList();
        }
    }

    private record VoteCall(String memberId, CompletableFuture<RequestVoteResponse> response) {
    }

    private record AppendCall(
            String memberId, AppendEntriesRequest request, CompletableFuture<AppendEntriesResponse> response) {
    }

    private static final class ManualScheduler implements ElectionTimer.Scheduler {

        private final List<ManualTask> tasks = new ArrayList<>();
        private final List<Duration> delays = new ArrayList<>();

        @Override
        public ElectionTimer.ScheduledTask schedule(Duration delay, Runnable task) {
            ManualTask manualTask = new ManualTask(task);
            tasks.add(manualTask);
            delays.add(delay);
            return manualTask;
        }

        void fire(int index) {
            tasks.get(index).run();
        }

        int taskCount() {
            return tasks.size();
        }

        Duration delayAt(int index) {
            return delays.get(index);
        }
    }

    private static final class ManualTask implements ElectionTimer.ScheduledTask {

        private final Runnable task;

        private ManualTask(Runnable task) {
            this.task = task;
        }

        @Override
        public void cancel() {
        }

        private void run() {
            task.run();
        }
    }
}
