package com.example.ds.raft.rpc;

import static com.example.ds.raft.rpc.RpcValidation.requireNonBlank;
import static com.example.ds.raft.rpc.RpcValidation.requireNonNegative;

public record RequestVoteRequest(long term, String candidateId, long lastLogIndex, long lastLogTerm) {

    public RequestVoteRequest {
        requireNonNegative(term, "term");
        requireNonBlank(candidateId, "candidateId");
        requireNonNegative(lastLogIndex, "lastLogIndex");
        requireNonNegative(lastLogTerm, "lastLogTerm");
    }
}
