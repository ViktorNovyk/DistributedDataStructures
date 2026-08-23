package com.example.ds.raft.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import com.example.ds.raft.core.RaftClusterConfig;
import org.junit.jupiter.api.Test;

class RaftPropertiesTest {

    @Test
    void validatesStaticThreeNodeMembershipAndKeepsQuorumAtTwoWhenOnePeerIsUnavailable() {
        RaftProperties properties = validProperties();

        properties.validate();

        assertEquals(3, properties.clusterSize());
        assertEquals(2, properties.quorumSize());
        assertEquals(Map.of(
                "n1", URI.create("http://127.0.0.1:8081"),
                "n2", URI.create("http://127.0.0.1:8082"),
                "n3", URI.create("http://127.0.0.1:8083")), properties.getMembers());
    }

    @Test
    void rejectsMembershipWithoutTheLocalNode() {
        RaftProperties properties = validProperties();
        properties.setNodeId("n4");

        assertThrows(IllegalArgumentException.class, properties::validate);
    }

    @Test
    void rejectsDuplicateMemberUrls() {
        RaftProperties properties = validProperties();
        properties.setMembers(Map.of(
                "n1", URI.create("http://127.0.0.1:8081"),
                "n2", URI.create("http://127.0.0.1:8081"),
                "n3", URI.create("http://127.0.0.1:8083")));

        assertThrows(IllegalArgumentException.class, properties::validate);
    }

    @Test
    void rejectsInvalidTimerRelationships() {
        RaftProperties properties = validProperties();
        properties.setHeartbeatInterval(Duration.ofMillis(500));

        assertThrows(IllegalArgumentException.class, properties::validate);

        properties = validProperties();
        properties.setElectionTimeoutMin(Duration.ofMillis(901));
        properties.setElectionTimeoutMax(Duration.ofMillis(900));
        assertThrows(IllegalArgumentException.class, properties::validate);
    }

    @Test
    void clusterConfigDefensivelyOwnsValidatedStaticMembership() {
        Set<String> members = new java.util.LinkedHashSet<>(Set.of("n1", "n2", "n3"));
        RaftClusterConfig config = new RaftClusterConfig("n1", members);
        members.clear();

        assertEquals(Set.of("n1", "n2", "n3"), config.memberIds());
        assertEquals(Set.of("n2", "n3"), config.peerIds());
        assertEquals(2, config.quorumSize());
        assertThrows(IllegalArgumentException.class, () -> new RaftClusterConfig("n4", Set.of("n1", "n2", "n3")));
        assertThrows(IllegalArgumentException.class, () -> new RaftClusterConfig("n1", Set.of()));
    }

    private static RaftProperties validProperties() {
        RaftProperties properties = new RaftProperties();
        properties.setNodeId("n1");
        properties.setMembers(Map.of(
                "n1", URI.create("http://127.0.0.1:8081"),
                "n2", URI.create("http://127.0.0.1:8082"),
                "n3", URI.create("http://127.0.0.1:8083")));
        return properties;
    }
}
