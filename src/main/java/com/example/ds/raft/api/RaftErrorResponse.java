package com.example.ds.raft.api;

/** Stable public error variants with only their contractually relevant fields. */
public sealed interface RaftErrorResponse
        permits RaftErrorResponse.NotLeader, RaftErrorResponse.CommitTimeout, RaftErrorResponse.InvalidCommand {

    String code();

    String message();

    static NotLeader notLeader(String leaderId) {
        return new NotLeader("NOT_LEADER", "This node is not the leader", leaderId);
    }

    static CommitTimeout commitTimeout(long index, long term) {
        return new CommitTimeout("COMMIT_TIMEOUT", "Command was not committed before the timeout", index, term);
    }

    static InvalidCommand invalidCommand() {
        return new InvalidCommand("INVALID_COMMAND", "Command must not be blank");
    }

    record NotLeader(String code, String message, String leaderId) implements RaftErrorResponse {
    }

    record CommitTimeout(String code, String message, long index, long term) implements RaftErrorResponse {
    }

    record InvalidCommand(String code, String message) implements RaftErrorResponse {
    }
}
