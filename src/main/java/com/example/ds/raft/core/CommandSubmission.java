package com.example.ds.raft.core;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/** A locally accepted client command and its eventual application result. */
public record CommandSubmission(LogEntry entry, CompletableFuture<LogEntry> completion) {

    public CommandSubmission {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(completion, "completion");
    }
}
