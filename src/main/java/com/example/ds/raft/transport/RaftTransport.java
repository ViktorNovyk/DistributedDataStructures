package com.example.ds.raft.transport;

import com.example.ds.raft.rpc.AppendEntriesRequest;
import com.example.ds.raft.rpc.AppendEntriesResponse;
import com.example.ds.raft.rpc.RequestVoteRequest;
import com.example.ds.raft.rpc.RequestVoteResponse;
import java.util.concurrent.CompletableFuture;

/** Asynchronous peer RPC boundary; transports address only configured member IDs. */
public interface RaftTransport {

    CompletableFuture<RequestVoteResponse> requestVote(String memberId, RequestVoteRequest request);

    CompletableFuture<AppendEntriesResponse> appendEntries(String memberId, AppendEntriesRequest request);
}
