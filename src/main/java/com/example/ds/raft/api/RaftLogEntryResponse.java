package com.example.ds.raft.api;

/** A log entry with state derived from the snapshot's commit and apply indexes. */
public record RaftLogEntryResponse(long index, long term, String command, boolean committed, boolean applied) {
}
