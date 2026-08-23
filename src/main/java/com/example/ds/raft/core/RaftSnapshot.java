package com.example.ds.raft.core;

import java.util.List;
import java.util.Map;

/** Immutable state observed under the node lock. */
public record RaftSnapshot(
        String nodeId,
        Role role,
        long currentTerm,
        String votedFor,
        String leaderId,
        long commitIndex,
        long lastApplied,
        List<LogEntry> log,
        List<String> appliedCommands,
        long electionGeneration,
        long leadershipGeneration,
        Map<String, Long> nextIndex,
        Map<String, Long> matchIndex) {

    public RaftSnapshot {
        log = List.copyOf(log);
        appliedCommands = List.copyOf(appliedCommands);
        nextIndex = Map.copyOf(nextIndex);
        matchIndex = Map.copyOf(matchIndex);
    }
}
