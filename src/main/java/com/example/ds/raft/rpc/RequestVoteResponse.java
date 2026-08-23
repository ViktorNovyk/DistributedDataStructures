package com.example.ds.raft.rpc;

import static com.example.ds.raft.rpc.RpcValidation.requireNonNegative;

public record RequestVoteResponse(long term, boolean voteGranted) {

    public RequestVoteResponse {
        requireNonNegative(term, "term");
    }
}
