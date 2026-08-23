package com.example.ds.raft.api;

import java.util.List;
import java.util.Map;

/** Immutable observability response; it never exposes mutable Raft core state. */
public record RaftStatusResponse(
        String nodeId,
        String role,
        long currentTerm,
        String leaderId,
        long commitIndex,
        long lastApplied,
        List<String> members,
        List<RaftLogEntryResponse> log,
        List<String> appliedCommands,
        Map<String, Long> nextIndex,
        Map<String, Long> matchIndex) {
}
