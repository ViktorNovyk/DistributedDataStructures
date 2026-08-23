package com.example.ds.raft.transport;

import com.example.ds.raft.config.RaftProperties;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Test-profile peer traffic gate. It is deliberately outside Raft state: a
 * blocked exchange must look like an unavailable transport, not a Raft reply.
 */
@Component
@Profile("integration-test")
public final class NetworkPartition {

    private static final NetworkPartition UNRESTRICTED = new NetworkPartition();

    private final String nodeId;
    private final Set<String> blockedPeers;

    private NetworkPartition() {
        nodeId = null;
        blockedPeers = Set.of();
    }

    @Autowired
    public NetworkPartition(RaftProperties properties) {
        RaftProperties configuredProperties = Objects.requireNonNull(properties, "properties");
        configuredProperties.validate();
        nodeId = configuredProperties.getNodeId();
        blockedPeers = ConcurrentHashMap.newKeySet();
    }

    public static NetworkPartition unrestricted() {
        return UNRESTRICTED;
    }

    public boolean allowsOutbound(String peerId) {
        return !blockedPeers.contains(peerId);
    }

    public boolean allowsInbound(String peerId) {
        return !blockedPeers.contains(peerId);
    }

    public void setBlocked(String peerId, boolean blocked) {
        if (nodeId == null) {
            throw new IllegalStateException("the unrestricted partition cannot be changed");
        }
        if (peerId == null || peerId.isBlank()) {
            throw new IllegalArgumentException("peerId must not be blank");
        }
        if (nodeId.equals(peerId)) {
            throw new IllegalArgumentException("a node cannot partition itself");
        }
        if (blocked) {
            blockedPeers.add(peerId);
        } else {
            blockedPeers.remove(peerId);
        }
    }
}
