package com.example.ds.raft.core;

import com.example.ds.raft.rpc.AppendEntriesRequest;
import com.example.ds.raft.rpc.AppendEntriesResponse;
import com.example.ds.raft.rpc.RequestVoteRequest;
import com.example.ds.raft.rpc.RequestVoteResponse;

/** Peer-to-peer Raft protocol receiver surface. */
public interface RaftRpcHandler {

    RequestVoteResponse handleRequestVote(RequestVoteRequest request);

    AppendEntriesResponse handleAppendEntries(AppendEntriesRequest request);
}
