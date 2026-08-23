package com.example.ds.raft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.ds.DemoApplication;
import com.example.ds.raft.api.RaftStatusResponse;
import com.example.ds.raft.config.RaftProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

class RaftSelfTestIntegrationTest {

    private static final Duration POLL_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(50);

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).build();
    private final Map<String, NodeContext> nodes = new LinkedHashMap<>();
    private final Map<String, String> lastSnapshots = new LinkedHashMap<>();
    private final Map<String, RaftStatusResponse> lastStatuses = new LinkedHashMap<>();
    private final ScenarioNarrator narrator = new ScenarioNarrator();

    @Test
    @DisplayName("Raft completes the seven-step partition and recovery scenario")
    void sevenStepRaftScenarioCompletesOverRealLoopbackHttp() throws Exception {
        Scenario scenario = Scenario.reserve();

        try (scenario) {
            narrator.scenarioStarted(scenario.members);
            runStep(1, "Start two nodes and elect a leader", () -> step1ElectInitialLeader(scenario));
            runStep(2, "Post msg1 and msg2, then commit them", () -> step2CommitInitialMessages(scenario));
            runStep(3, "Start the third node and catch it up", () -> step3CatchUpLateNode(scenario));
            runStep(4, "Partition the old leader and elect a replacement", () -> step4ElectReplacement(scenario));
            runStep(5, "Post msg3 and msg4 through the new leader", () -> step5CommitOnMajority(scenario));
            runStep(6, "Post msg5 through the isolated old leader", () -> step6RejectOrTimeoutOldLeader(scenario));
            runStep(7, "Heal the partition and replace the conflict", () -> step7HealAndRepair(scenario));
        } finally {
            closeContexts();
        }
        narrator.scenarioPassed();
    }

    private void step1ElectInitialLeader(Scenario scenario) throws Exception {
        scenario.n1 = startNode("n1", scenario.n1Port, scenario.members);
        scenario.n2 = startNode("n2", scenario.n2Port, scenario.members);
        scenario.initialPair = List.of(scenario.n1, scenario.n2);

        Map<String, RaftStatusResponse> initialElection = awaitStatuses(
                "exactly one leader elected and recognized by its follower",
                scenario.initialPair,
                statuses -> hasExactlyOneLeader(statuses) && followerRecognizesLeader(statuses));
        scenario.oldLeader = leaderOf(initialElection, scenario.initialPair);
        scenario.oldLeaderTerm = initialElection.get(scenario.oldLeader.nodeId()).currentTerm();
        narrator.result("initial leader is " + scenario.oldLeader.nodeId() + " in term " + scenario.oldLeaderTerm);

        assertEquals(3, initialElection.get("n1").members().size());
        assertTrue(initialElection.get("n1").members().contains("n3"));
        assertEquals(2, scenario.oldLeader.context().getBean(RaftProperties.class).quorumSize());
        narrator.result("static membership is 3 nodes; quorum remains 2 while n3 is offline");
    }

    private void step2CommitInitialMessages(Scenario scenario) throws Exception {
        assertEquals(201, postCommandAndReport(scenario.oldLeader, "msg1").statusCode());
        assertEquals(201, postCommandAndReport(scenario.oldLeader, "msg2").statusCode());
        awaitStatuses("msg1 and msg2 committed and applied on the initial pair", scenario.initialPair, statuses -> allMatch(
                statuses, status -> hasCommittedAndAppliedCommands(status, List.of("msg1", "msg2"))));
    }

    private void step3CatchUpLateNode(Scenario scenario) throws Exception {
        scenario.n3 = startNode("n3", scenario.n3Port, scenario.members);
        scenario.allNodes = List.of(scenario.n1, scenario.n2, scenario.n3);
        awaitStatuses("n3 caught up with msg1 and msg2", scenario.allNodes, statuses -> allMatch(
                statuses, status -> hasCommittedAndAppliedCommands(status, List.of("msg1", "msg2"))));
    }

    private void step4ElectReplacement(Scenario scenario) throws Exception {
        scenario.majoritySide = scenario.allNodes.stream()
                .filter(node -> !node.nodeId().equals(scenario.oldLeader.nodeId()))
                .toList();
        narrator.action("isolate " + scenario.oldLeader.nodeId() + " from " + nodeIds(scenario.majoritySide)
                + " in both directions");
        blockBidirectionally(scenario.oldLeader, scenario.majoritySide, true);
        narrator.result("partition is active; the two-node side still has quorum");

        Map<String, RaftStatusResponse> replacementElection = awaitStatuses(
                "a replacement leader elected in a higher term",
                scenario.majoritySide,
                statuses -> hasExactlyOneLeader(statuses)
                        && followerRecognizesLeader(statuses)
                        && leaderTerm(statuses) > scenario.oldLeaderTerm);
        scenario.newLeader = leaderOf(replacementElection, scenario.majoritySide);
        assertNotEquals(scenario.oldLeader.nodeId(), scenario.newLeader.nodeId());
        narrator.result("replacement leader is " + scenario.newLeader.nodeId() + " in term "
                + replacementElection.get(scenario.newLeader.nodeId()).currentTerm());
        narrator.checkpoint("cluster view while partitioned", readStatuses(scenario.allNodes));
    }

    private void step5CommitOnMajority(Scenario scenario) throws Exception {
        assertEquals(201, postCommandAndReport(scenario.newLeader, "msg3").statusCode());
        assertEquals(201, postCommandAndReport(scenario.newLeader, "msg4").statusCode());
        awaitStatuses("msg3 and msg4 committed and applied on the majority side", scenario.majoritySide, statuses -> allMatch(
                statuses, status -> hasCommittedAndAppliedCommands(status, List.of("msg1", "msg2", "msg3", "msg4"))));
    }

    private void step6RejectOrTimeoutOldLeader(Scenario scenario) throws Exception {
        HttpResult isolatedCommand = postCommandAndReport(scenario.oldLeader, "msg5");
        assertTrue(
                isolatedCommand.statusCode() == 503 || isolatedCommand.statusCode() == 409,
                () -> "isolated old leader returned " + isolatedCommand.statusCode() + ": " + isolatedCommand.body());
        assertNotEquals(201, isolatedCommand.statusCode());

        RaftStatusResponse isolatedOldLeader = status(scenario.oldLeader);
        int isolatedIndex = commandIndex(isolatedOldLeader, "msg5");
        if (isolatedIndex >= 0) {
            assertTrue(isolatedIndex + 1 > isolatedOldLeader.commitIndex());
            narrator.result("msg5 exists only as an uncommitted local entry at index " + (isolatedIndex + 1));
        } else {
            narrator.result("msg5 was rejected before append because the old node no longer considered itself leader");
        }
        assertFalse(isolatedOldLeader.appliedCommands().contains("msg5"));
        narrator.checkpoint("divergent logs before healing", readStatuses(scenario.allNodes));
    }

    private void step7HealAndRepair(Scenario scenario) throws Exception {
        narrator.action("restore traffic between " + scenario.oldLeader.nodeId() + " and "
                + nodeIds(scenario.majoritySide));
        blockBidirectionally(scenario.oldLeader, scenario.majoritySide, false);
        narrator.result("partition filters are cleared");
        awaitStatuses("old leader demoted and every log repaired", scenario.allNodes, statuses -> allMatch(
                statuses,
                status -> hasCommittedAndAppliedCommands(status, List.of("msg1", "msg2", "msg3", "msg4"))
                        && commandIndex(status, "msg5") < 0)
                && "FOLLOWER".equals(statuses.get(scenario.oldLeader.nodeId()).role())
                && statuses.get(scenario.oldLeader.nodeId()).currentTerm() > scenario.oldLeaderTerm);
        narrator.result("msg5 is absent everywhere; all four majority entries are committed and applied");
    }

    private void runStep(int number, String title, ThrowingAction action) throws Exception {
        narrator.beginStep(number, title);
        try {
            action.run();
            narrator.passStep();
        } catch (AssertionError | Exception failure) {
            narrator.failStep(failure, formatLastKnownStates());
            throw failure;
        }
    }

    private NodeContext startNode(String nodeId, PortReservation reservation, Map<String, URI> members) {
        reservation.release();
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("server.address", "127.0.0.1");
        properties.put("server.port", reservation.port());
        properties.put("spring.jmx.enabled", false);
        properties.put("spring.main.banner-mode", "off");
        properties.put("logging.level.root", "WARN");
        properties.put("raft.node-id", nodeId);
        properties.put("raft.heartbeat-interval", "75ms");
        properties.put("raft.election-timeout-min", "500ms");
        properties.put("raft.election-timeout-max", "900ms");
        properties.put("raft.peer-rpc-timeout", "200ms");
        properties.put("raft.client-commit-timeout", "1200ms");
        members.forEach((memberId, uri) -> properties.put("raft.members." + memberId, uri.toString()));

        ConfigurableApplicationContext context = new SpringApplicationBuilder(DemoApplication.class)
                .profiles("integration-test")
                .properties(properties)
                .run();
        NodeContext node = new NodeContext(nodeId, members.get(nodeId), context);
        nodes.put(nodeId, node);
        narrator.action("started " + nodeId + " at " + node.baseUri());
        return node;
    }

    private void blockBidirectionally(NodeContext oldLeader, List<NodeContext> peers, boolean blocked) throws Exception {
        for (NodeContext peer : peers) {
            setPartition(oldLeader, peer.nodeId(), blocked);
            setPartition(peer, oldLeader.nodeId(), blocked);
        }
    }

    private void setPartition(NodeContext node, String peerId, boolean blocked) throws Exception {
        HttpResult result = request(
                node.baseUri().resolve("/private/raft/test/partitions"),
                objectMapper.writeValueAsString(Map.of("peerId", peerId, "blocked", blocked)));
        assertEquals(204, result.statusCode(), () -> "partition control failed: " + result.body());
    }

    private HttpResult postCommand(NodeContext node, String command) throws Exception {
        return request(node.baseUri().resolve("/public/raft/commands"), objectMapper.writeValueAsString(Map.of("command", command)));
    }

    private HttpResult postCommandAndReport(NodeContext node, String command) throws Exception {
        narrator.action("POST " + command + " to " + node.nodeId());
        HttpResult result = postCommand(node, command);
        narrator.result(node.nodeId() + " returned HTTP " + result.statusCode() + responseBodySuffix(result.body()));
        return result;
    }

    private HttpResult request(URI target, String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(target)
                .timeout(HTTP_TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        return new HttpResult(response.statusCode(), response.body());
    }

    private Map<String, RaftStatusResponse> awaitStatuses(
            String description, List<NodeContext> expectedNodes, Predicate<Map<String, RaftStatusResponse>> condition) throws Exception {
        Instant deadline = Instant.now().plus(POLL_TIMEOUT);
        long startedAt = System.nanoTime();
        while (Instant.now().isBefore(deadline)) {
            Map<String, RaftStatusResponse> statuses = readAvailableStatuses(expectedNodes);
            boolean complete = statuses.size() == expectedNodes.size();
            if (complete && condition.test(statuses)) {
                narrator.observed(description, elapsedSince(startedAt), statuses);
                return statuses;
            }
            Thread.sleep(POLL_INTERVAL);
        }
        throw new AssertionError("timed out waiting for " + description + System.lineSeparator() + formatLastKnownStates());
    }

    private Map<String, RaftStatusResponse> readAvailableStatuses(List<NodeContext> expectedNodes) throws Exception {
        Map<String, RaftStatusResponse> statuses = new LinkedHashMap<>();
        for (NodeContext node : expectedNodes) {
            try {
                statuses.put(node.nodeId(), status(node));
            } catch (IOException exception) {
                lastSnapshots.put(node.nodeId(), "GET failed: " + exception.getMessage());
                break;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw exception;
            }
        }
        return statuses;
    }

    private Map<String, RaftStatusResponse> readStatuses(List<NodeContext> expectedNodes) throws Exception {
        Map<String, RaftStatusResponse> statuses = readAvailableStatuses(expectedNodes);
        if (statuses.size() != expectedNodes.size()) {
            throw new IOException("could not read every node status" + System.lineSeparator() + formatLastKnownStates());
        }
        return statuses;
    }

    private RaftStatusResponse status(NodeContext node) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(node.baseUri().resolve("/public/raft"))
                .timeout(HTTP_TIMEOUT)
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("status endpoint returned " + response.statusCode());
        }
        lastSnapshots.put(node.nodeId(), response.body());
        RaftStatusResponse raftStatus = objectMapper.readValue(response.body(), RaftStatusResponse.class);
        lastStatuses.put(node.nodeId(), raftStatus);
        return raftStatus;
    }

    private String formatLastKnownStates() {
        if (nodes.isEmpty()) {
            return "  no nodes started";
        }
        StringBuilder output = new StringBuilder("  last known cluster state:");
        for (String nodeId : nodes.keySet()) {
            output.append(System.lineSeparator()).append("    ");
            RaftStatusResponse status = lastStatuses.get(nodeId);
            if (status != null) {
                output.append(formatStatus(status));
            } else {
                output.append(nodeId).append("  ").append(lastSnapshots.getOrDefault(nodeId, "no status received"));
            }
        }
        return output.toString();
    }

    private static String responseBodySuffix(String body) {
        return body == null || body.isBlank() ? "" : ": " + body;
    }

    private static Duration elapsedSince(long startedAt) {
        return Duration.ofNanos(System.nanoTime() - startedAt);
    }

    private static List<String> nodeIds(List<NodeContext> nodeContexts) {
        return nodeContexts.stream().map(NodeContext::nodeId).toList();
    }

    private static String formatStatus(RaftStatusResponse status) {
        StringBuilder output = new StringBuilder();
        output.append(String.format(
                "%-2s  %-9s term=%-2d leader=%-2s commit=%-2d applied=%-2d log=%s",
                status.nodeId(),
                status.role(),
                status.currentTerm(),
                status.leaderId() == null ? "-" : status.leaderId(),
                status.commitIndex(),
                status.lastApplied(),
                formatLog(status)));
        if (!status.matchIndex().isEmpty()) {
            output.append(" match=").append(status.matchIndex()).append(" next=").append(status.nextIndex());
        }
        return output.toString();
    }

    private static String formatLog(RaftStatusResponse status) {
        if (status.log().isEmpty()) {
            return "[]";
        }
        List<String> entries = status.log().stream()
                .map(entry -> entry.index() + ":t" + entry.term() + ":" + entry.command() + "["
                        + (entry.committed() ? "C" : "-") + (entry.applied() ? "A" : "-") + "]")
                .toList();
        return entries.toString();
    }

    private static boolean hasExactlyOneLeader(Map<String, RaftStatusResponse> statuses) {
        return statuses.values().stream().filter(status -> "LEADER".equals(status.role())).count() == 1;
    }

    private static boolean followerRecognizesLeader(Map<String, RaftStatusResponse> statuses) {
        String leaderId = statuses.values().stream()
                .filter(status -> "LEADER".equals(status.role()))
                .map(RaftStatusResponse::nodeId)
                .findFirst()
                .orElseThrow();
        return statuses.values().stream()
                .filter(status -> !status.nodeId().equals(leaderId))
                .allMatch(status -> "FOLLOWER".equals(status.role()) && leaderId.equals(status.leaderId()));
    }

    private static long leaderTerm(Map<String, RaftStatusResponse> statuses) {
        return statuses.values().stream()
                .filter(status -> "LEADER".equals(status.role()))
                .mapToLong(RaftStatusResponse::currentTerm)
                .findFirst()
                .orElseThrow();
    }

    private static NodeContext leaderOf(Map<String, RaftStatusResponse> statuses, List<NodeContext> candidates) {
        String leaderId = statuses.values().stream()
                .filter(status -> "LEADER".equals(status.role()))
                .map(RaftStatusResponse::nodeId)
                .findFirst()
                .orElseThrow();
        return candidates.stream().filter(node -> node.nodeId().equals(leaderId)).findFirst().orElseThrow();
    }

    private static boolean allMatch(
            Map<String, RaftStatusResponse> statuses, Predicate<RaftStatusResponse> condition) {
        return statuses.values().stream().allMatch(condition);
    }

    private static boolean hasCommittedAndAppliedCommands(RaftStatusResponse status, List<String> commands) {
        if (!commands.equals(status.appliedCommands())
                || status.commitIndex() != commands.size()
                || status.lastApplied() != commands.size()
                || status.log().size() != commands.size()) {
            return false;
        }
        for (int index = 0; index < commands.size(); index++) {
            if (!commands.get(index).equals(status.log().get(index).command())
                    || !status.log().get(index).committed()
                    || !status.log().get(index).applied()) {
                return false;
            }
        }
        return true;
    }

    private static int commandIndex(RaftStatusResponse status, String command) {
        for (int index = 0; index < status.log().size(); index++) {
            if (command.equals(status.log().get(index).command())) {
                return index;
            }
        }
        return -1;
    }

    private static Map<String, URI> members(int n1Port, int n2Port, int n3Port) {
        Map<String, URI> members = new LinkedHashMap<>();
        members.put("n1", URI.create("http://127.0.0.1:" + n1Port));
        members.put("n2", URI.create("http://127.0.0.1:" + n2Port));
        members.put("n3", URI.create("http://127.0.0.1:" + n3Port));
        return members;
    }

    private void closeContexts() {
        List<NodeContext> startedNodes = new ArrayList<>(nodes.values());
        for (int index = startedNodes.size() - 1; index >= 0; index--) {
            startedNodes.get(index).context().close();
        }
        nodes.clear();
    }

    @FunctionalInterface
    private interface ThrowingAction {

        void run() throws Exception;
    }

    private static final class Scenario implements AutoCloseable {

        private final PortReservation n1Port;
        private final PortReservation n2Port;
        private final PortReservation n3Port;
        private final Map<String, URI> members;

        private NodeContext n1;
        private NodeContext n2;
        private NodeContext n3;
        private List<NodeContext> initialPair;
        private List<NodeContext> allNodes;
        private List<NodeContext> majoritySide;
        private NodeContext oldLeader;
        private NodeContext newLeader;
        private long oldLeaderTerm;

        private Scenario(PortReservation n1Port, PortReservation n2Port, PortReservation n3Port) {
            this.n1Port = n1Port;
            this.n2Port = n2Port;
            this.n3Port = n3Port;
            members = members(n1Port.port(), n2Port.port(), n3Port.port());
        }

        static Scenario reserve() throws IOException {
            return new Scenario(PortReservation.reserve(), PortReservation.reserve(), PortReservation.reserve());
        }

        @Override
        public void close() {
            n1Port.close();
            n2Port.close();
            n3Port.close();
        }
    }

    private static final class ScenarioNarrator {

        private final long scenarioStartedAt = System.nanoTime();
        private long stepStartedAt;
        private int stepNumber;
        private String stepTitle;

        void scenarioStarted(Map<String, URI> members) {
            System.out.println();
            System.out.println("RAFT SELF-TEST: seven-step partition and recovery scenario");
            System.out.println("  configured members: " + members);
            System.out.println("  log flags: C=committed, A=applied, -=pending");
        }

        void beginStep(int number, String title) {
            stepNumber = number;
            stepTitle = title;
            stepStartedAt = System.nanoTime();
            System.out.println();
            System.out.println("STEP " + number + "/7 - " + title);
        }

        void action(String description) {
            System.out.println("  ACTION   " + description);
        }

        void result(String description) {
            System.out.println("  RESULT   " + description);
        }

        void observed(String description, Duration elapsed, Map<String, RaftStatusResponse> statuses) {
            System.out.println("  REACHED  " + description + " after " + elapsed.toMillis() + " ms");
            printStatuses(statuses);
        }

        void checkpoint(String description, Map<String, RaftStatusResponse> statuses) {
            System.out.println("  STATE    " + description);
            printStatuses(statuses);
        }

        void passStep() {
            System.out.println("PASS STEP " + stepNumber + "/7 after " + elapsedSince(stepStartedAt).toMillis() + " ms");
        }

        void failStep(Throwable failure, String lastKnownStates) {
            System.out.println("FAIL STEP " + stepNumber + "/7 - " + stepTitle);
            System.out.println("  " + failure.getClass().getSimpleName() + ": " + failure.getMessage());
            System.out.println(lastKnownStates);
        }

        void scenarioPassed() {
            System.out.println();
            System.out.println("RAFT SELF-TEST PASSED in " + elapsedSince(scenarioStartedAt).toMillis() + " ms");
        }

        private static void printStatuses(Map<String, RaftStatusResponse> statuses) {
            statuses.values().forEach(status -> System.out.println("    " + formatStatus(status)));
        }
    }

    private record NodeContext(String nodeId, URI baseUri, ConfigurableApplicationContext context) {
    }

    private record HttpResult(int statusCode, String body) {
    }

    private static final class PortReservation implements AutoCloseable {

        private final ServerSocket socket;
        private final int port;

        private PortReservation(ServerSocket socket) {
            this.socket = socket;
            port = socket.getLocalPort();
        }

        static PortReservation reserve() throws IOException {
            return new PortReservation(new ServerSocket(0, 0, InetAddress.getLoopbackAddress()));
        }

        int port() {
            return port;
        }

        void release() {
            close();
        }

        @Override
        public void close() {
            try {
                socket.close();
            } catch (IOException exception) {
                throw new IllegalStateException("could not release loopback port reservation", exception);
            }
        }
    }
}
