package com.example.ds.raft.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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

class ElectionTest {

    @Test
    void followerTimeoutStartsAnElectionWithSelfVoteAndRestartsItsRandomizedDeadline() {
        Fixture fixture = fixture(3);
        fixture.node().start();

        fixture.scheduler().fire(0);

        RaftSnapshot snapshot = fixture.node().snapshot();
        assertEquals(Role.CANDIDATE, snapshot.role());
        assertEquals(1, snapshot.currentTerm());
        assertEquals("n1", snapshot.votedFor());
        assertNull(snapshot.leaderId());
        assertEquals(2, fixture.transport().voteCalls().size());
        assertEquals(1, fixture.transport().voteCalls().getFirst().request().term());
        assertEquals("n1", fixture.transport().voteCalls().getFirst().request().candidateId());
        assertEquals(2, fixture.scheduler().delays().size());
        assertEquals(Duration.ofMillis(500), fixture.scheduler().delays().get(0));
        assertEquals(Duration.ofMillis(600), fixture.scheduler().delays().get(1));
    }

    @Test
    void sameTermMajorityElectsLeaderAndImmediatelySendsEmptyHeartbeats() {
        Fixture fixture = fixture(3);
        fixture.node().start();
        fixture.scheduler().fire(0);

        fixture.transport().voteCall("n2", 1).response().complete(new RequestVoteResponse(1, true));

        RaftSnapshot snapshot = fixture.node().snapshot();
        assertEquals(Role.LEADER, snapshot.role());
        assertEquals(1, snapshot.currentTerm());
        assertEquals("n1", snapshot.leaderId());
        assertEquals(2, fixture.transport().appendCalls().size());
        for (AppendCall call : fixture.transport().appendCalls()) {
            assertEquals(1, call.request().term());
            assertEquals("n1", call.request().leaderId());
            assertEquals(0, call.request().prevLogIndex());
            assertEquals(0, call.request().prevLogTerm());
            assertEquals(List.of(), call.request().entries());
            assertEquals(0, call.request().leaderCommit());
        }
    }

    @Test
    void duplicateAndStaleVoteResponsesCannotWinOrChangeAnElection() {
        Fixture fixture = fixture(5);
        fixture.node().start();
        fixture.scheduler().fire(0);

        FakeTransport transport = fixture.transport();
        transport.voteCall("n2", 1).response().complete(new RequestVoteResponse(1, true));
        transport.voteCall("n3", 1).response().complete(new RequestVoteResponse(0, true));

        assertEquals(Role.CANDIDATE, fixture.node().snapshot().role());
        assertEquals(1, fixture.node().snapshot().currentTerm());
        fixture.node().handleVoteResponse("n2", 1, fixture.node().snapshot().electionGeneration(), new RequestVoteResponse(1, true));
        assertEquals(Role.CANDIDATE, fixture.node().snapshot().role());

        transport.voteCall("n4", 1).response().complete(new RequestVoteResponse(1, true));
        assertEquals(Role.LEADER, fixture.node().snapshot().role());
        transport.voteCall("n5", 1).response().complete(new RequestVoteResponse(1, true));
        assertEquals(Role.LEADER, fixture.node().snapshot().role());
        assertEquals(1, fixture.node().snapshot().currentTerm());
    }

    @Test
    void splitVoteRetriesInANewTermAndCanceledTimerCallbacksAreIgnored() {
        Fixture fixture = fixture(3);
        fixture.node().start();
        fixture.scheduler().fire(0);
        fixture.transport().voteCall("n2", 1).response().complete(new RequestVoteResponse(1, false));
        fixture.transport().voteCall("n3", 1).response().complete(new RequestVoteResponse(1, false));

        fixture.scheduler().fire(1);
        assertEquals(2, fixture.node().snapshot().currentTerm());
        assertEquals(Role.CANDIDATE, fixture.node().snapshot().role());
        assertEquals(4, fixture.transport().voteCalls().size());
        assertEquals(2, fixture.transport().voteCalls().get(2).request().term());
        assertEquals(2, fixture.transport().voteCalls().get(3).request().term());

        fixture.scheduler().fire(0);
        assertEquals(2, fixture.node().snapshot().currentTerm());
    }

    @Test
    void higherTermResponsesAndRequestsDemoteCandidatesAndLeaders() {
        Fixture candidateFixture = fixture(3);
        candidateFixture.node().start();
        candidateFixture.scheduler().fire(0);
        candidateFixture.transport().voteCall("n2", 1).response().complete(new RequestVoteResponse(2, false));

        assertEquals(Role.FOLLOWER, candidateFixture.node().snapshot().role());
        assertEquals(2, candidateFixture.node().snapshot().currentTerm());
        assertNull(candidateFixture.node().snapshot().votedFor());

        Fixture leaderFixture = fixture(3);
        leaderFixture.node().start();
        leaderFixture.scheduler().fire(0);
        leaderFixture.transport().voteCall("n2", 1).response().complete(new RequestVoteResponse(1, true));
        leaderFixture.node().handleRequestVote(new RequestVoteRequest(2, "n2", 0, 0));

        assertEquals(Role.FOLLOWER, leaderFixture.node().snapshot().role());
        assertEquals(2, leaderFixture.node().snapshot().currentTerm());
        assertEquals("n2", leaderFixture.node().snapshot().votedFor());
    }

    @Test
    void aLeaderThatRejectsAHigherTermVoteRequestStillGetsAnElectionDeadline() {
        Fixture fixture = fixture(3);
        assertTrue(fixture.node().handleAppendEntries(new AppendEntriesRequest(
                0, "n2", 0, 0, List.of(new LogEntry(1, 0, "existing")), 0)).success());
        fixture.node().start();
        fixture.scheduler().fire(0);
        fixture.transport().voteCall("n2", 1).response().complete(new RequestVoteResponse(1, true));
        int nextTask = fixture.scheduler().taskCount();

        RequestVoteResponse rejected = fixture.node().handleRequestVote(new RequestVoteRequest(2, "n2", 0, 0));

        assertFalse(rejected.voteGranted());
        assertEquals(Role.FOLLOWER, fixture.node().snapshot().role());
        assertEquals(nextTask + 1, fixture.scheduler().taskCount());

        fixture.scheduler().fire(nextTask);
        assertEquals(Role.CANDIDATE, fixture.node().snapshot().role());
        assertEquals(3, fixture.node().snapshot().currentTerm());
    }

    @Test
    void staleHeartbeatResponseCannotChangeANewerFollowerState() {
        Fixture fixture = fixture(3);
        fixture.node().start();
        fixture.scheduler().fire(0);
        fixture.transport().voteCall("n2", 1).response().complete(new RequestVoteResponse(1, true));
        AppendCall oldHeartbeat = fixture.transport().appendCall("n2", 1);

        fixture.node().handleRequestVote(new RequestVoteRequest(2, "n2", 0, 0));
        oldHeartbeat.response().complete(new AppendEntriesResponse(1, true));

        RaftSnapshot snapshot = fixture.node().snapshot();
        assertEquals(Role.FOLLOWER, snapshot.role());
        assertEquals(2, snapshot.currentTerm());
        assertEquals("n2", snapshot.votedFor());
    }

    @Test
    void singleMemberElectionWinsWithItsSelfVote() {
        Fixture fixture = fixture(1);
        fixture.node().start();

        fixture.scheduler().fire(0);

        assertEquals(Role.LEADER, fixture.node().snapshot().role());
        assertEquals("n1", fixture.node().snapshot().leaderId());
        assertTrue(fixture.transport().voteCalls().isEmpty());
        assertTrue(fixture.transport().appendCalls().isEmpty());
    }

    private static Fixture fixture(int memberCount) {
        RaftProperties properties = new RaftProperties();
        properties.setNodeId("n1");
        Map<String, URI> members = new LinkedHashMap<>();
        for (int index = 1; index <= memberCount; index++) {
            members.put("n" + index, URI.create("http://127.0.0.1:" + (8080 + index)));
        }
        properties.setMembers(members);
        properties.setElectionTimeoutMin(Duration.ofMillis(500));
        properties.setElectionTimeoutMax(Duration.ofMillis(900));

        ManualScheduler scheduler = new ManualScheduler();
        FakeTransport transport = new FakeTransport();
        ElectionTimer timer = new ElectionTimer(
                properties.getElectionTimeoutMin(),
                properties.getElectionTimeoutMax(),
                new SequenceRandom(0, 100_000_000, 200_000_000),
                scheduler);
        return new Fixture(RaftNodeTestFactory.create(properties, transport, timer, scheduler), transport, scheduler);
    }

    private record Fixture(RaftNode node, FakeTransport transport, ManualScheduler scheduler) {
    }

    private static final class FakeTransport implements RaftTransport {

        private final List<VoteCall> voteCalls = new ArrayList<>();
        private final List<AppendCall> appendCalls = new ArrayList<>();

        @Override
        public CompletableFuture<RequestVoteResponse> requestVote(String memberId, RequestVoteRequest request) {
            CompletableFuture<RequestVoteResponse> response = new CompletableFuture<>();
            voteCalls.add(new VoteCall(memberId, request, response));
            return response;
        }

        @Override
        public CompletableFuture<AppendEntriesResponse> appendEntries(String memberId, AppendEntriesRequest request) {
            CompletableFuture<AppendEntriesResponse> response = new CompletableFuture<>();
            appendCalls.add(new AppendCall(memberId, request, response));
            return response;
        }

        List<VoteCall> voteCalls() {
            return List.copyOf(voteCalls);
        }

        List<AppendCall> appendCalls() {
            return List.copyOf(appendCalls);
        }

        VoteCall voteCall(String memberId, long term) {
            return voteCalls.stream()
                    .filter(call -> call.memberId().equals(memberId) && call.request().term() == term)
                    .findFirst()
                    .orElseThrow();
        }

        AppendCall appendCall(String memberId, long term) {
            return appendCalls.stream()
                    .filter(call -> call.memberId().equals(memberId) && call.request().term() == term)
                    .findFirst()
                    .orElseThrow();
        }
    }

    private record VoteCall(String memberId, RequestVoteRequest request, CompletableFuture<RequestVoteResponse> response) {
    }

    private record AppendCall(
            String memberId, AppendEntriesRequest request, CompletableFuture<AppendEntriesResponse> response) {
    }

    private static final class ManualScheduler implements ElectionTimer.Scheduler {

        private final List<ManualTask> tasks = new ArrayList<>();
        private final List<Duration> delays = new ArrayList<>();

        @Override
        public ElectionTimer.ScheduledTask schedule(Duration delay, Runnable task) {
            ManualTask scheduledTask = new ManualTask(task);
            delays.add(delay);
            tasks.add(scheduledTask);
            return scheduledTask;
        }

        void fire(int taskIndex) {
            tasks.get(taskIndex).run();
        }

        int taskCount() {
            return tasks.size();
        }

        List<Duration> delays() {
            return List.copyOf(delays);
        }
    }

    private static final class ManualTask implements ElectionTimer.ScheduledTask {

        private final Runnable runnable;
        private boolean cancelled;

        private ManualTask(Runnable runnable) {
            this.runnable = runnable;
        }

        @Override
        public void cancel() {
            cancelled = true;
        }

        private void run() {
            runnable.run();
        }
    }

    private static final class SequenceRandom implements RandomGenerator {

        private final long[] values;
        private int index;

        private SequenceRandom(long... values) {
            this.values = values;
        }

        @Override
        public long nextLong() {
            return values[index++ % values.length];
        }

        @Override
        public long nextLong(long origin, long bound) {
            return origin + Math.floorMod(nextLong(), bound - origin);
        }
    }
}
