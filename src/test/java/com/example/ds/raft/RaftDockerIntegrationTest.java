package com.example.ds.raft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.example.ds.raft.api.RaftStatusResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.model.ContainerNetwork;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.output.Slf4jLogConsumer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

@Testcontainers(disabledWithoutDocker = true)
class RaftDockerIntegrationTest {

    private static final DockerImageName JAVA_IMAGE =
            DockerImageName.parse("eclipse-temurin:25.0.3_9-jre-noble");
    private static final int CONTAINER_PORT = 8080;
    private static final Duration POLL_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(100);
    private static final Path APPLICATION_CLASSES = Path.of("target/classes").toAbsolutePath();
    private static final Path RUNTIME_LIBRARIES = Path.of("target/test-runtime-libs").toAbsolutePath();

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).build();
    private final Map<String, RaftStatusResponse> lastStatuses = new LinkedHashMap<>();
    private final ScenarioNarrator narrator = new ScenarioNarrator();

    @Test
    @DisplayName("Raft completes the seven-step scenario across Docker network partitioning")
    void sevenStepRaftScenarioCompletesAcrossDockerNetworkPartition() throws Exception {
        try (QuietTestcontainersLogging ignored = new QuietTestcontainersLogging();
                Network raftNetwork = Network.newNetwork()) {
            DockerScenario scenario = new DockerScenario(raftNetwork);
            narrator.scenarioStarted();
            try (scenario) {
                runStep(1, "Start two containers and elect a leader", () -> step1ElectInitialLeader(scenario));
                runStep(2, "Post msg1 and msg2, then commit them", () -> step2CommitInitialMessages(scenario));
                runStep(3, "Start the third container and catch it up", () -> step3CatchUpLateNode(scenario));
                runStep(4, "Disconnect the old leader from the Raft network", () -> step4ElectReplacement(scenario));
                runStep(5, "Post msg3 and msg4 through the new leader", () -> step5CommitOnMajority(scenario));
                runStep(6, "Post msg5 through the isolated old leader", () -> step6RejectOrTimeoutOldLeader(scenario));
                runStep(7, "Reconnect the old leader and repair its log", () -> step7HealAndRepair(scenario));
            }
        }
        narrator.scenarioPassed();
    }

    private void step1ElectInitialLeader(DockerScenario scenario) throws Exception {
        scenario.n1 = startNode("n1", scenario.newControlNetwork(), scenario.raftNetwork);
        scenario.startedNodes.add(scenario.n1);
        scenario.n2 = startNode("n2", scenario.newControlNetwork(), scenario.raftNetwork);
        scenario.startedNodes.add(scenario.n2);
        scenario.initialPair = List.of(scenario.n1, scenario.n2);

        Map<String, RaftStatusResponse> initialElection = awaitStatuses(
                "exactly one leader elected and recognized by its follower",
                scenario.initialPair,
                RaftDockerIntegrationTest::hasExactlyOneRecognizedLeader);
        scenario.oldLeader = leaderOf(initialElection, scenario.initialPair);
        scenario.oldLeaderTerm = initialElection.get(scenario.oldLeader.nodeId()).currentTerm();
        narrator.result("initial leader is " + scenario.oldLeader.nodeId() + " in term " + scenario.oldLeaderTerm);
        assertEquals(3, initialElection.get("n1").members().size());
        narrator.result("static membership is 3 nodes; quorum remains 2 while n3 is offline");
    }

    private void step2CommitInitialMessages(DockerScenario scenario) throws Exception {
        assertEquals(201, postCommandAndReport(scenario.oldLeader, "msg1").statusCode());
        assertEquals(201, postCommandAndReport(scenario.oldLeader, "msg2").statusCode());
        awaitStatuses("msg1 and msg2 committed and applied on the initial pair", scenario.initialPair, statuses -> allMatch(
                statuses, status -> hasCommittedAndAppliedCommands(status, List.of("msg1", "msg2"))));
    }

    private void step3CatchUpLateNode(DockerScenario scenario) throws Exception {
        scenario.n3 = startNode("n3", scenario.newControlNetwork(), scenario.raftNetwork);
        scenario.startedNodes.add(scenario.n3);
        scenario.allNodes = List.of(scenario.n1, scenario.n2, scenario.n3);
        awaitStatuses("n3 caught up with msg1 and msg2", scenario.allNodes, statuses -> allMatch(
                statuses, status -> hasCommittedAndAppliedCommands(status, List.of("msg1", "msg2"))));
    }

    private void step4ElectReplacement(DockerScenario scenario) throws Exception {
        scenario.majoritySide = scenario.allNodes.stream()
                .filter(node -> !node.nodeId().equals(scenario.oldLeader.nodeId()))
                .toList();
        narrator.action("disconnect " + scenario.oldLeader.nodeId()
                + " from the Raft network; its mapped client endpoint stays available");
        disconnectFromRaftNetwork(scenario.oldLeader, scenario.raftNetwork);
        narrator.result("the two remaining containers retain peer connectivity and quorum");

        Map<String, RaftStatusResponse> replacementElection = awaitStatuses(
                "a replacement leader elected in a higher term",
                scenario.majoritySide,
                statuses -> hasExactlyOneRecognizedLeader(statuses) && leaderTerm(statuses) > scenario.oldLeaderTerm);
        scenario.newLeader = leaderOf(replacementElection, scenario.majoritySide);
        assertNotEquals(scenario.oldLeader.nodeId(), scenario.newLeader.nodeId());
        narrator.result("replacement leader is " + scenario.newLeader.nodeId() + " in term "
                + replacementElection.get(scenario.newLeader.nodeId()).currentTerm());
        narrator.checkpoint("cluster view while Docker-partitioned", readStatuses(scenario.allNodes));
    }

    private void step5CommitOnMajority(DockerScenario scenario) throws Exception {
        assertEquals(201, postCommandAndReport(scenario.newLeader, "msg3").statusCode());
        assertEquals(201, postCommandAndReport(scenario.newLeader, "msg4").statusCode());
        awaitStatuses("msg3 and msg4 committed and applied on the majority side", scenario.majoritySide, statuses -> allMatch(
                statuses,
                status -> hasCommittedAndAppliedCommands(status, List.of("msg1", "msg2", "msg3", "msg4"))));
    }

    private void step6RejectOrTimeoutOldLeader(DockerScenario scenario) throws Exception {
        HttpResult isolatedCommand = postCommandAndReport(scenario.oldLeader, "msg5");
        assertTrue(
                isolatedCommand.statusCode() == 503 || isolatedCommand.statusCode() == 409,
                () -> "isolated old leader returned " + isolatedCommand.statusCode() + ": " + isolatedCommand.body());
        RaftStatusResponse isolatedStatus = status(scenario.oldLeader);
        int isolatedIndex = commandIndex(isolatedStatus, "msg5");
        if (isolatedIndex >= 0) {
            assertTrue(isolatedIndex + 1 > isolatedStatus.commitIndex());
            narrator.result("msg5 exists only as an uncommitted local entry at index " + (isolatedIndex + 1));
        } else {
            narrator.result("msg5 was rejected before append because the old node no longer considered itself leader");
        }
        assertFalse(isolatedStatus.appliedCommands().contains("msg5"));
        narrator.checkpoint("divergent logs before reconnecting", readStatuses(scenario.allNodes));
    }

    private void step7HealAndRepair(DockerScenario scenario) throws Exception {
        narrator.action("reconnect " + scenario.oldLeader.nodeId() + " with alias "
                + scenario.oldLeader.nodeId() + "-raft");
        reconnectToRaftNetwork(scenario.oldLeader, scenario.raftNetwork);
        narrator.result("peer traffic is restored while the mapped client endpoint remains unchanged");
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
            narrator.failStep(failure);
            throw failure;
        }
    }

    private DockerNode startNode(String nodeId, Network controlNetwork, Network raftNetwork) {
        narrator.action("start " + nodeId + " container and wait for its public status endpoint");
        GenericContainer<?> container = new GenericContainer<>(JAVA_IMAGE)
                .withNetwork(controlNetwork)
                .withNetworkAliases(nodeId + "-control")
                .withExposedPorts(CONTAINER_PORT)
                .withCopyFileToContainer(MountableFile.forHostPath(APPLICATION_CLASSES), "/app/classes")
                .withCopyFileToContainer(MountableFile.forHostPath(RUNTIME_LIBRARIES), "/app/lib")
                .withCommand(javaCommand(nodeId))
                .waitingFor(Wait.forHttp("/public/raft").forStatusCode(200).withStartupTimeout(POLL_TIMEOUT))
                .withLogConsumer(new Slf4jLogConsumer(org.slf4j.LoggerFactory.getLogger("raft-docker-" + nodeId)));
        container.start();

        DockerNode node = new DockerNode(
                nodeId,
                URI.create("http://" + container.getHost() + ":" + container.getMappedPort(CONTAINER_PORT)),
                container);
        reconnectToRaftNetwork(node, raftNetwork);
        narrator.result("started " + nodeId + " at " + node.baseUri() + " with Raft alias " + nodeId + "-raft");
        return node;
    }

    private static String[] javaCommand(String nodeId) {
        return new String[] {
            "java",
            "-cp",
            "/app/classes:/app/lib/*",
            "com.example.ds.DemoApplication",
            "--server.port=" + CONTAINER_PORT,
            "--spring.jmx.enabled=false",
            "--spring.main.banner-mode=off",
            "--logging.level.root=WARN",
            "--raft.node-id=" + nodeId,
            "--raft.heartbeat-interval=75ms",
            "--raft.election-timeout-min=500ms",
            "--raft.election-timeout-max=900ms",
            "--raft.peer-rpc-timeout=200ms",
            "--raft.client-commit-timeout=1200ms",
            "--raft.members.n1=http://n1-raft:" + CONTAINER_PORT,
            "--raft.members.n2=http://n2-raft:" + CONTAINER_PORT,
            "--raft.members.n3=http://n3-raft:" + CONTAINER_PORT
        };
    }

    private static void disconnectFromRaftNetwork(DockerNode node, Network raftNetwork) {
        DockerClientFactory.instance()
                .client()
                .disconnectFromNetworkCmd()
                .withContainerId(node.container().getContainerId())
                .withNetworkId(raftNetwork.getId())
                .exec();
    }

    private static void reconnectToRaftNetwork(DockerNode node, Network raftNetwork) {
        DockerClientFactory.instance()
                .client()
                .connectToNetworkCmd()
                .withContainerId(node.container().getContainerId())
                .withNetworkId(raftNetwork.getId())
                .withContainerNetwork(new ContainerNetwork().withAliases(node.nodeId() + "-raft"))
                .exec();
    }

    private HttpResult postCommand(DockerNode node, String command) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(node.baseUri().resolve("/public/raft/commands"))
                .timeout(HTTP_TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(Map.of("command", command))))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        return new HttpResult(response.statusCode(), response.body());
    }

    private HttpResult postCommandAndReport(DockerNode node, String command) throws Exception {
        narrator.action("POST " + command + " to " + node.nodeId() + " at " + node.baseUri());
        HttpResult result = postCommand(node, command);
        narrator.result(node.nodeId() + " returned HTTP " + result.statusCode() + responseBodySuffix(result.body()));
        return result;
    }

    private Map<String, RaftStatusResponse> awaitStatuses(
            String description, List<DockerNode> nodes, Predicate<Map<String, RaftStatusResponse>> condition) throws Exception {
        Instant deadline = Instant.now().plus(POLL_TIMEOUT);
        long startedAt = System.nanoTime();
        while (Instant.now().isBefore(deadline)) {
            Map<String, RaftStatusResponse> statuses = readAvailableStatuses(nodes);
            if (statuses.size() == nodes.size() && condition.test(statuses)) {
                narrator.observed(description, elapsedSince(startedAt), statuses);
                return statuses;
            }
            Thread.sleep(POLL_INTERVAL);
        }
        throw new AssertionError("timed out waiting for " + description + System.lineSeparator() + formatLastStatuses(nodes));
    }

    private Map<String, RaftStatusResponse> readAvailableStatuses(List<DockerNode> nodes) throws Exception {
        Map<String, RaftStatusResponse> statuses = new LinkedHashMap<>();
        for (DockerNode node : nodes) {
            try {
                statuses.put(node.nodeId(), status(node));
            } catch (IOException exception) {
                break;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw exception;
            }
        }
        return statuses;
    }

    private Map<String, RaftStatusResponse> readStatuses(List<DockerNode> nodes) throws Exception {
        Map<String, RaftStatusResponse> statuses = readAvailableStatuses(nodes);
        if (statuses.size() != nodes.size()) {
            throw new IOException("could not read every node status" + System.lineSeparator() + formatLastStatuses(nodes));
        }
        return statuses;
    }

    private RaftStatusResponse status(DockerNode node) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(node.baseUri().resolve("/public/raft"))
                .timeout(HTTP_TIMEOUT)
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("status endpoint returned " + response.statusCode());
        }
        RaftStatusResponse status = objectMapper.readValue(response.body(), RaftStatusResponse.class);
        lastStatuses.put(node.nodeId(), status);
        return status;
    }

    private String formatLastStatuses(List<DockerNode> nodes) {
        StringBuilder output = new StringBuilder("  last known cluster state:");
        for (DockerNode node : nodes) {
            output.append(System.lineSeparator())
                    .append("    ");
            RaftStatusResponse status = lastStatuses.get(node.nodeId());
            output.append(status == null ? node.nodeId() + "  no status received" : formatStatus(status));
        }
        return output.toString();
    }

    private static String responseBodySuffix(String body) {
        return body == null || body.isBlank() ? "" : ": " + body;
    }

    private static Duration elapsedSince(long startedAt) {
        return Duration.ofNanos(System.nanoTime() - startedAt);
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
        return status.log().stream()
                .map(entry -> entry.index() + ":t" + entry.term() + ":" + entry.command() + "["
                        + (entry.committed() ? "C" : "-") + (entry.applied() ? "A" : "-") + "]")
                .toList()
                .toString();
    }

    private static boolean hasExactlyOneRecognizedLeader(Map<String, RaftStatusResponse> statuses) {
        if (statuses.values().stream().filter(status -> "LEADER".equals(status.role())).count() != 1) {
            return false;
        }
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

    private static DockerNode leaderOf(Map<String, RaftStatusResponse> statuses, List<DockerNode> candidates) {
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

    @FunctionalInterface
    private interface ThrowingAction {

        void run() throws Exception;
    }

    private static final class DockerScenario implements AutoCloseable {

        private final Network raftNetwork;
        private final List<Network> controlNetworks = new ArrayList<>();
        private final List<DockerNode> startedNodes = new ArrayList<>();

        private DockerNode n1;
        private DockerNode n2;
        private DockerNode n3;
        private List<DockerNode> initialPair;
        private List<DockerNode> allNodes;
        private List<DockerNode> majoritySide;
        private DockerNode oldLeader;
        private DockerNode newLeader;
        private long oldLeaderTerm;

        private DockerScenario(Network raftNetwork) {
            this.raftNetwork = raftNetwork;
        }

        private Network newControlNetwork() {
            Network network = Network.newNetwork();
            controlNetworks.add(network);
            return network;
        }

        @Override
        public void close() {
            for (int index = startedNodes.size() - 1; index >= 0; index--) {
                startedNodes.get(index).close();
            }
            for (int index = controlNetworks.size() - 1; index >= 0; index--) {
                controlNetworks.get(index).close();
            }
        }
    }

    private static final class QuietTestcontainersLogging implements AutoCloseable {

        private final Logger testcontainersLogger = (Logger) LoggerFactory.getLogger("org.testcontainers");
        private final Logger containerLogger = (Logger) LoggerFactory.getLogger("tc");
        private final Level previousTestcontainersLevel = testcontainersLogger.getLevel();
        private final Level previousContainerLevel = containerLogger.getLevel();

        private QuietTestcontainersLogging() {
            testcontainersLogger.setLevel(Level.WARN);
            containerLogger.setLevel(Level.WARN);
        }

        @Override
        public void close() {
            testcontainersLogger.setLevel(previousTestcontainersLevel);
            containerLogger.setLevel(previousContainerLevel);
        }
    }

    private final class ScenarioNarrator {

        private final long scenarioStartedAt = System.nanoTime();
        private long stepStartedAt;
        private int stepNumber;
        private String stepTitle;

        void scenarioStarted() {
            System.out.println();
            System.out.println("RAFT DOCKER SELF-TEST: seven-step partition and recovery scenario");
            System.out.println("  topology: dedicated control network per node; peer aliases on a shared Raft network");
            System.out.println("  runtime profile: production (no application-level partition fixture)");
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

        void failStep(Throwable failure) {
            System.out.println("FAIL STEP " + stepNumber + "/7 - " + stepTitle);
            System.out.println("  " + failure.getClass().getSimpleName() + ": " + failure.getMessage());
            if (lastStatuses.isEmpty()) {
                System.out.println("  no node status received");
            } else {
                System.out.println("  last known cluster state:");
                lastStatuses.values().forEach(status -> System.out.println("    " + formatStatus(status)));
            }
        }

        void scenarioPassed() {
            System.out.println();
            System.out.println("RAFT DOCKER SELF-TEST PASSED in " + elapsedSince(scenarioStartedAt).toMillis() + " ms");
        }

        private void printStatuses(Map<String, RaftStatusResponse> statuses) {
            statuses.values().forEach(status -> System.out.println("    " + formatStatus(status)));
        }
    }

    private record DockerNode(String nodeId, URI baseUri, GenericContainer<?> container) implements AutoCloseable {

        @Override
        public void close() {
            container.close();
        }
    }

    private record HttpResult(int statusCode, String body) {
    }
}
