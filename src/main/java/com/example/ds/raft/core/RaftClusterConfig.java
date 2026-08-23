package com.example.ds.raft.core;

import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Immutable protocol membership for one statically configured Raft cluster. */
public record RaftClusterConfig(String nodeId, Set<String> memberIds) {

    public RaftClusterConfig {
        if (nodeId == null || nodeId.isBlank()) {
            throw new IllegalArgumentException("raft.node-id must not be blank");
        }
        memberIds = Objects.requireNonNull(memberIds, "memberIds");
        if (memberIds.isEmpty()) {
            throw new IllegalArgumentException("raft.members must not be empty");
        }
        if (!memberIds.contains(nodeId)) {
            throw new IllegalArgumentException("raft.node-id must be present in raft.members");
        }
        if (memberIds.stream().anyMatch(memberId -> memberId == null || memberId.isBlank())) {
            throw new IllegalArgumentException("raft.members must not contain a blank node ID");
        }
        memberIds = Set.copyOf(memberIds);
    }

    public int quorumSize() {
        return memberIds.size() / 2 + 1;
    }

    public Set<String> peerIds() {
        return memberIds.stream()
                .filter(memberId -> !memberId.equals(nodeId))
                .collect(Collectors.toUnmodifiableSet());
    }
}
