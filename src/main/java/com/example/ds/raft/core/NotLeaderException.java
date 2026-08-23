package com.example.ds.raft.core;

/** Raised when a client submission cannot remain owned by this node. */
public final class NotLeaderException extends RuntimeException {

    private final String leaderId;

    NotLeaderException(String leaderId) {
        super("this node is not the leader");
        this.leaderId = leaderId;
    }

    public String leaderId() {
        return leaderId;
    }
}
