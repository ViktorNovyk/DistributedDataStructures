package com.example.ds.raft.rpc;

import static com.example.ds.raft.rpc.RpcValidation.requireNonBlank;
import static com.example.ds.raft.rpc.RpcValidation.requireNonNegative;

import com.example.ds.raft.core.LogEntry;
import java.util.List;
import java.util.Objects;

public record AppendEntriesRequest(
        long term,
        String leaderId,
        long prevLogIndex,
        long prevLogTerm,
        List<LogEntry> entries,
        long leaderCommit) {

    public AppendEntriesRequest {
        requireNonNegative(term, "term");
        requireNonBlank(leaderId, "leaderId");
        requireNonNegative(prevLogIndex, "prevLogIndex");
        requireNonNegative(prevLogTerm, "prevLogTerm");
        entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
        requireNonNegative(leaderCommit, "leaderCommit");

        long expectedIndex = prevLogIndex + 1;
        for (LogEntry entry : entries) {
            Objects.requireNonNull(entry, "entries must not contain nulls");
            if (entry.index() != expectedIndex++) {
                throw new IllegalArgumentException("entries must be contiguous after prevLogIndex");
            }
        }
    }
}
