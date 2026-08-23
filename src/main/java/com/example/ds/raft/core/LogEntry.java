package com.example.ds.raft.core;

/** An immutable Raft command at its one-based logical log index. */
public record LogEntry(long index, long term, String command) {

    public LogEntry {
        if (index <= 0) {
            throw new IllegalArgumentException("log entry index must be positive");
        }
        if (term < 0) {
            throw new IllegalArgumentException("log entry term must not be negative");
        }
        if (command == null || command.isBlank()) {
            throw new IllegalArgumentException("log entry command must not be blank");
        }
    }
}
