package com.example.ds.raft.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.nullValue;

import com.example.ds.raft.config.RaftProperties;
import com.example.ds.raft.core.ElectionTimer;
import com.example.ds.raft.core.RaftClusterConfig;
import com.example.ds.raft.core.RaftNode;
import com.example.ds.raft.core.RaftNodeTestFactory;
import com.example.ds.raft.rpc.AppendEntriesRequest;
import com.example.ds.raft.rpc.AppendEntriesResponse;
import com.example.ds.raft.rpc.PrivateRaftController;
import com.example.ds.raft.rpc.RequestVoteRequest;
import com.example.ds.raft.rpc.RequestVoteResponse;
import com.example.ds.raft.transport.RaftTransport;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class RaftControllerTest {

    @Test
    void commandValidationAndNonLeaderResponsesUseTheStablePublicErrorSchema() throws Exception {
        RaftProperties properties = properties();
        RaftNode node = RaftNodeTestFactory.create(properties);
        MockMvc mvc = mvc(node, properties);

        mvc.perform(post("/public/raft/commands").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_COMMAND"));

        mvc.perform(post("/public/raft/commands").contentType(MediaType.APPLICATION_JSON).content("{\"command\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_COMMAND"))
                .andExpect(jsonPath("$.message").value("Command must not be blank"))
                .andExpect(jsonPath("$.leaderId").doesNotExist());

        mvc.perform(post("/public/raft/commands").contentType(MediaType.APPLICATION_JSON).content("{\"command\":\"one\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_LEADER"))
                .andExpect(jsonPath("$.message").value("This node is not the leader"))
                .andExpect(jsonPath("$.leaderId").value(nullValue()));

        node.handleAppendEntries(new AppendEntriesRequest(1, "n2", 0, 0, List.of(), 0));
        mvc.perform(post("/public/raft/commands").contentType(MediaType.APPLICATION_JSON).content("{\"command\":\"one\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_LEADER"))
                .andExpect(jsonPath("$.leaderId").value("n2"));
    }

    @Test
    void aCommittedAndAppliedLeaderCommandReturnsCreated() throws Exception {
        Fixture fixture = fixture(1);
        electLeader(fixture);
        MockMvc mvc = mvc(fixture.node(), fixture.properties());

        mvc.perform(post("/public/raft/commands").contentType(MediaType.APPLICATION_JSON).content("{\"command\":\"msg1\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.index").value(1))
                .andExpect(jsonPath("$.term").value(1))
                .andExpect(jsonPath("$.command").value("msg1"))
                .andExpect(jsonPath("$.committed").value(true))
                .andExpect(jsonPath("$.applied").value(true));
    }

    @Test
    void anUncommittedLeaderCommandTimesOutWithItsLogPosition() throws Exception {
        Fixture fixture = fixture(3);
        electLeader(fixture);
        MockMvc mvc = mvc(fixture.node(), fixture.properties());
        int timeoutTask = fixture.scheduler().taskCount();

        MvcResult result = mvc.perform(post("/public/raft/commands")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"command\":\"msg1\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();
        fixture.scheduler().fire(timeoutTask);

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch(result))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("COMMIT_TIMEOUT"))
                .andExpect(jsonPath("$.message").value("Command was not committed before the timeout"))
                .andExpect(jsonPath("$.index").value(1))
                .andExpect(jsonPath("$.term").value(1))
                .andExpect(jsonPath("$.leaderId").doesNotExist());
    }

    @Test
    void statusIsACoherentSnapshotWithDerivedFlagsAndLeaderOnlyReplicationMaps() throws Exception {
        Fixture leader = fixture(1);
        electLeader(leader);
        leader.node().submitCommand("msg1").completion().join();
        MockMvc leaderMvc = mvc(leader.node(), leader.properties());

        leaderMvc.perform(get("/public/raft"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodeId").value("n1"))
                .andExpect(jsonPath("$.role").value("LEADER"))
                .andExpect(jsonPath("$.currentTerm").value(1))
                .andExpect(jsonPath("$.leaderId").value("n1"))
                .andExpect(jsonPath("$.commitIndex").value(1))
                .andExpect(jsonPath("$.lastApplied").value(1))
                .andExpect(jsonPath("$.members.length()").value(1))
                .andExpect(jsonPath("$.log[0].committed").value(true))
                .andExpect(jsonPath("$.log[0].applied").value(true))
                .andExpect(jsonPath("$.appliedCommands[0]").value("msg1"))
                .andExpect(jsonPath("$.nextIndex").isMap())
                .andExpect(jsonPath("$.matchIndex").isMap());

        RaftProperties followerProperties = properties();
        RaftNode follower = RaftNodeTestFactory.create(followerProperties);
        MockMvc followerMvc = mvc(follower, followerProperties);
        followerMvc.perform(get("/public/raft"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leaderId").value(nullValue()))
                .andExpect(jsonPath("$.nextIndex").isEmpty())
                .andExpect(jsonPath("$.matchIndex").isEmpty());
    }

    @Test
    void privateRoutesSerializeRpcResponsesAndDelegateToTheLockedReceiver() throws Exception {
        RaftProperties properties = properties();
        RaftNode node = RaftNodeTestFactory.create(properties);
        MockMvc mvc = mvc(node, properties);

        mvc.perform(post("/private/raft/request-vote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"term\":1,\"candidateId\":\"n2\",\"lastLogIndex\":0,\"lastLogTerm\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.term").value(1))
                .andExpect(jsonPath("$.voteGranted").value(true));

        mvc.perform(post("/private/raft/append-entries")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"term\":1,\"leaderId\":\"n2\",\"prevLogIndex\":0,\"prevLogTerm\":0,\"entries\":[],\"leaderCommit\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.term").value(1))
                .andExpect(jsonPath("$.success").value(true));
    }

    private static MockMvc mvc(RaftNode node, RaftProperties properties) {
        RaftClusterConfig clusterConfig = new RaftClusterConfig(properties.getNodeId(), properties.memberIds());
        return MockMvcBuilders.standaloneSetup(new RaftController(node, node, clusterConfig), new PrivateRaftController(node))
                .build();
    }

    private static Fixture fixture(int members) {
        RaftProperties properties = properties(members);
        ManualScheduler scheduler = new ManualScheduler();
        FakeTransport transport = new FakeTransport();
        ElectionTimer electionTimer = new ElectionTimer(
                properties.getElectionTimeoutMin(), properties.getElectionTimeoutMax(), RandomGenerator.getDefault(), scheduler);
        return new Fixture(
                properties,
                RaftNodeTestFactory.create(properties, transport, electionTimer, scheduler),
                transport,
                scheduler);
    }

    private static void electLeader(Fixture fixture) {
        fixture.node().start();
        fixture.scheduler().fire(0);
        if (fixture.properties().clusterSize() > 1) {
            fixture.transport().vote("n2").complete(new RequestVoteResponse(1, true));
        }
    }

    private static RaftProperties properties() {
        return properties(3);
    }

    private static RaftProperties properties(int members) {
        RaftProperties properties = new RaftProperties();
        properties.setNodeId("n1");
        Map<String, URI> configuredMembers = new java.util.LinkedHashMap<>();
        for (int index = 1; index <= members; index++) {
            configuredMembers.put("n" + index, URI.create("http://127.0.0.1:" + (8080 + index)));
        }
        properties.setMembers(configuredMembers);
        properties.setHeartbeatInterval(Duration.ofMillis(100));
        properties.setElectionTimeoutMin(Duration.ofMillis(500));
        properties.setElectionTimeoutMax(Duration.ofMillis(900));
        properties.setClientCommitTimeout(Duration.ofSeconds(2));
        return properties;
    }

    private record Fixture(RaftProperties properties, RaftNode node, FakeTransport transport, ManualScheduler scheduler) {
    }

    private static final class FakeTransport implements RaftTransport {

        private final Map<String, CompletableFuture<RequestVoteResponse>> votes = new java.util.HashMap<>();

        @Override
        public CompletableFuture<RequestVoteResponse> requestVote(String memberId, RequestVoteRequest request) {
            CompletableFuture<RequestVoteResponse> response = new CompletableFuture<>();
            votes.put(memberId, response);
            return response;
        }

        @Override
        public CompletableFuture<AppendEntriesResponse> appendEntries(String memberId, AppendEntriesRequest request) {
            return new CompletableFuture<>();
        }

        CompletableFuture<RequestVoteResponse> vote(String memberId) {
            return votes.get(memberId);
        }
    }

    private static final class ManualScheduler implements ElectionTimer.Scheduler {

        private final List<Runnable> tasks = new ArrayList<>();

        @Override
        public ElectionTimer.ScheduledTask schedule(Duration delay, Runnable task) {
            tasks.add(task);
            return () -> { };
        }

        int taskCount() {
            return tasks.size();
        }

        void fire(int index) {
            tasks.get(index).run();
        }
    }
}
