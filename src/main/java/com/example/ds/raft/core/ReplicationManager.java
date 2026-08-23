package com.example.ds.raft.core;

import com.example.ds.raft.rpc.AppendEntriesResponse;
import com.example.ds.raft.transport.RaftTransport;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Owns one serialized AppendEntries worker for each configured peer. */
final class ReplicationManager {

    interface Port {
        ReplicationWork buildReplicationWork(String peerId, long capturedLeadershipGeneration);

        ReplicationResult handleReplicationResponse(
                String peerId, ReplicationWork work, AppendEntriesResponse response);
    }

    private final Map<String, FollowerReplicator> replicators = new LinkedHashMap<>();

    ReplicationManager(
            Set<String> peerIds,
            Port port,
            RaftTransport transport,
            Duration heartbeatInterval,
            ElectionTimer.Scheduler scheduler) {
        Objects.requireNonNull(peerIds, "peerIds");
        for (String peerId : peerIds) {
            replicators.put(peerId, new FollowerReplicator(peerId, port, transport, heartbeatInterval, scheduler));
        }
    }

    void activate(long leadershipGeneration) {
        for (FollowerReplicator replicator : replicators.values()) {
            replicator.activate(leadershipGeneration);
        }
    }

    void trigger() {
        for (FollowerReplicator replicator : replicators.values()) {
            replicator.trigger();
        }
    }

    void stop() {
        for (FollowerReplicator replicator : replicators.values()) {
            replicator.stop();
        }
    }
}
