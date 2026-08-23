package com.example.ds.raft.core;

/** Raised when a locally accepted command has not applied by its client deadline. */
public final class CommitTimeoutException extends RuntimeException {

    private final long index;
    private final long term;

    CommitTimeoutException(long index, long term) {
        super("command was not committed before the timeout");
        this.index = index;
        this.term = term;
    }

    public long index() {
        return index;
    }

    public long term() {
        return term;
    }
}
