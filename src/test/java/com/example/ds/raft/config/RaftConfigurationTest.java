package com.example.ds.raft.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.example.ds.raft.core.RaftClusterConfig;
import com.example.ds.raft.core.RaftLifecycle;
import com.example.ds.raft.rpc.RequestVoteRequest;
import com.example.ds.raft.rpc.RequestVoteResponse;
import java.util.Set;
import com.example.ds.raft.transport.HttpRaftTransport;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.web.client.RestClient;

class RaftConfigurationTest {

    @Test
    void mapsValidatedPropertiesToImmutableClusterConfig() {
        RaftProperties properties = properties(8082);

        RaftClusterConfig config = new RaftConfiguration().raftClusterConfig(properties);

        assertEquals("n1", config.nodeId());
        assertEquals(Set.of("n1", "n2", "n3"), config.memberIds());
        assertEquals(Set.of("n2", "n3"), config.peerIds());
        assertEquals(2, config.quorumSize());
    }

    @Test
    void springWiresTheLifecycleThroughItsNarrowInterfaceAndStopsTheNodeOnClose() {
        RaftProperties properties = properties(8082);
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean(RaftProperties.class, () -> properties);
        context.register(RaftConfiguration.class, RaftNodeLifecycle.class);
        context.refresh();

        RaftLifecycle lifecycle = context.getBean(RaftLifecycle.class);
        RaftNodeLifecycle adapter = context.getBean(RaftNodeLifecycle.class);
        assertTrue(lifecycle.isRunning());
        assertTrue(adapter.isRunning());

        context.close();

        assertFalse(lifecycle.isRunning());
        assertFalse(adapter.isRunning());
    }

    @Test
    void peerTimeoutReleasesTheBlockingHttpWorkerForLaterRpcCalls() throws Exception {
        ExecutorService serverExecutor = Executors.newCachedThreadPool();
        ExecutorService rpcExecutor = Executors.newSingleThreadExecutor();
        AtomicInteger requestCount = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(serverExecutor);
        server.createContext("/private/raft/request-vote", exchange -> respondToVote(exchange, requestCount.incrementAndGet()));
        server.start();

        try {
            RaftProperties properties = properties(server.getAddress().getPort());
            RaftConfiguration configuration = new RaftConfiguration();
            RestClient restClient = configuration.raftRestClient(properties, configuration.raftClusterConfig(properties));
            HttpRaftTransport transport = new HttpRaftTransport(properties, restClient, rpcExecutor);
            RequestVoteRequest request = new RequestVoteRequest(7, "n1", 0, 0);

            assertThrows(CompletionException.class, () -> transport.requestVote("n2", request).join());
            Thread.sleep(200);

            RequestVoteResponse response = assertTimeoutPreemptively(
                    Duration.ofSeconds(1), () -> transport.requestVote("n2", request).join());
            assertEquals(new RequestVoteResponse(7, true), response);
            assertEquals(2, requestCount.get());
        } finally {
            server.stop(0);
            serverExecutor.shutdownNow();
            rpcExecutor.shutdownNow();
        }
    }

    private static void respondToVote(HttpExchange exchange, int requestNumber) throws IOException {
        try (exchange) {
            exchange.getRequestBody().readAllBytes();
            if (requestNumber == 1) {
                try {
                    Thread.sleep(700);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = "{\"term\":7,\"voteGranted\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        } catch (IOException exception) {
            if (requestNumber != 1) {
                throw exception;
            }
        }
    }

    private static RaftProperties properties(int port) {
        RaftProperties properties = new RaftProperties();
        properties.setNodeId("n1");
        properties.setMembers(Map.of(
                "n1", URI.create("http://127.0.0.1:8081"),
                "n2", URI.create("http://127.0.0.1:" + port),
                "n3", URI.create("http://127.0.0.1:8083")));
        properties.setPeerRpcTimeout(Duration.ofMillis(100));
        return properties;
    }
}
