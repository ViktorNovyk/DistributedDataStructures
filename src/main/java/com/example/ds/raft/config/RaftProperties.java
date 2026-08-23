package com.example.ds.raft.config;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Static Raft membership and timing configuration for one process. */
@ConfigurationProperties(prefix = "raft")
public class RaftProperties {

    private String nodeId;
    private Map<String, URI> members = new LinkedHashMap<>();
    private Duration heartbeatInterval = Duration.ofMillis(100);
    private Duration electionTimeoutMin = Duration.ofMillis(500);
    private Duration electionTimeoutMax = Duration.ofMillis(900);
    private Duration peerRpcTimeout = Duration.ofMillis(200);
    private Duration clientCommitTimeout = Duration.ofSeconds(2);

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public Map<String, URI> getMembers() {
        return Map.copyOf(members);
    }

    public void setMembers(Map<String, URI> members) {
        this.members = members == null ? new LinkedHashMap<>() : new LinkedHashMap<>(members);
    }

    public Duration getHeartbeatInterval() {
        return heartbeatInterval;
    }

    public void setHeartbeatInterval(Duration heartbeatInterval) {
        this.heartbeatInterval = heartbeatInterval;
    }

    public Duration getElectionTimeoutMin() {
        return electionTimeoutMin;
    }

    public void setElectionTimeoutMin(Duration electionTimeoutMin) {
        this.electionTimeoutMin = electionTimeoutMin;
    }

    public Duration getElectionTimeoutMax() {
        return electionTimeoutMax;
    }

    public void setElectionTimeoutMax(Duration electionTimeoutMax) {
        this.electionTimeoutMax = electionTimeoutMax;
    }

    public Duration getPeerRpcTimeout() {
        return peerRpcTimeout;
    }

    public void setPeerRpcTimeout(Duration peerRpcTimeout) {
        this.peerRpcTimeout = peerRpcTimeout;
    }

    public Duration getClientCommitTimeout() {
        return clientCommitTimeout;
    }

    public void setClientCommitTimeout(Duration clientCommitTimeout) {
        this.clientCommitTimeout = clientCommitTimeout;
    }

    public int clusterSize() {
        return members.size();
    }

    public int quorumSize() {
        return clusterSize() / 2 + 1;
    }

    public Set<String> memberIds() {
        return Set.copyOf(members.keySet());
    }

    /** Validates membership independently of whether any configured peer is reachable. */
    public void validate() {
        requireNonBlank(nodeId, "raft.node-id must not be blank");
        if (members.isEmpty()) {
            throw new IllegalArgumentException("raft.members must not be empty");
        }
        if (!members.containsKey(nodeId)) {
            throw new IllegalArgumentException("raft.node-id must be present in raft.members");
        }

        Set<URI> seenUris = new LinkedHashSet<>();
        for (Map.Entry<String, URI> member : members.entrySet()) {
            requireNonBlank(member.getKey(), "raft.members must not contain a blank node ID");
            URI uri = Objects.requireNonNull(member.getValue(), "raft.members must not contain a null URL");
            if (!uri.isAbsolute() || uri.getHost() == null
                    || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
                throw new IllegalArgumentException("raft.members URLs must be absolute HTTP(S) URLs");
            }
            if (!seenUris.add(uri.normalize())) {
                throw new IllegalArgumentException("raft.members must not contain duplicate URLs");
            }
        }

        requirePositive(heartbeatInterval, "raft.heartbeat-interval");
        requirePositive(electionTimeoutMin, "raft.election-timeout-min");
        requirePositive(electionTimeoutMax, "raft.election-timeout-max");
        requirePositive(peerRpcTimeout, "raft.peer-rpc-timeout");
        requirePositive(clientCommitTimeout, "raft.client-commit-timeout");
        if (electionTimeoutMin.compareTo(electionTimeoutMax) > 0) {
            throw new IllegalArgumentException("raft.election-timeout-min must not exceed raft.election-timeout-max");
        }
        if (heartbeatInterval.compareTo(electionTimeoutMin) >= 0) {
            throw new IllegalArgumentException("raft.heartbeat-interval must be less than raft.election-timeout-min");
        }
        if (peerRpcTimeout.compareTo(electionTimeoutMin) >= 0) {
            throw new IllegalArgumentException("raft.peer-rpc-timeout must be less than raft.election-timeout-min");
        }
    }

    private static void requireNonBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requirePositive(Duration value, String propertyName) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(propertyName + " must be positive");
        }
    }
}
