package com.example.ds.raft.rpc;

import static com.example.ds.raft.rpc.RpcValidation.requireNonNegative;

public record AppendEntriesResponse(long term, boolean success) {

    public AppendEntriesResponse {
        requireNonNegative(term, "term");
    }
}
