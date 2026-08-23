package com.example.ds.raft.core;

import com.example.ds.raft.config.RaftProperties;
import com.example.ds.raft.rpc.AppendEntriesRequest;
import com.example.ds.raft.rpc.AppendEntriesResponse;
import com.example.ds.raft.rpc.RequestVoteRequest;
import com.example.ds.raft.rpc.RequestVoteResponse;
import com.example.ds.raft.transport.RaftTransport;
import java.util.concurrent.CompletableFuture;
import java.util.random.RandomGenerator;

/** Explicit no-op runtime fakes for tests that exercise only locked protocol receivers. */
public final class RaftNodeTestFactory {

    private RaftNodeTestFactory() {
    }

    public static RaftNode create(RaftProperties properties) {
        ElectionTimer.Scheduler scheduler = (delay, task) -> () -> { };
        ElectionTimer timer = new ElectionTimer(
                properties.getElectionTimeoutMin(), properties.getElectionTimeoutMax(), RandomGenerator.getDefault(), scheduler);
        return create(properties, new NoopTransport(), timer, scheduler);
    }

    public static RaftNode create(
            RaftProperties properties,
            RaftTransport transport,
            ElectionTimer electionTimer,
            ElectionTimer.Scheduler scheduler) {
        properties.validate();
        return new RaftNode(
                new RaftClusterConfig(properties.getNodeId(), properties.memberIds()),
                transport,
                electionTimer,
                scheduler,
                properties.getHeartbeatInterval(),
                properties.getClientCommitTimeout());
    }

    private static final class NoopTransport implements RaftTransport {

        @Override
        public CompletableFuture<RequestVoteResponse> requestVote(String memberId, RequestVoteRequest request) {
            return new CompletableFuture<>();
        }

        @Override
        public CompletableFuture<AppendEntriesResponse> appendEntries(String memberId, AppendEntriesRequest request) {
            return new CompletableFuture<>();
        }
    }
}
