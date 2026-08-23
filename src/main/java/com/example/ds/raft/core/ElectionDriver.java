package com.example.ds.raft.core;

import com.example.ds.raft.rpc.RequestVoteResponse;
import com.example.ds.raft.transport.RaftTransport;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/** Delivers election timer and vote RPC effects without accessing Raft state directly. */
final class ElectionDriver {

    interface Port {
        boolean isCurrentElectionDeadline(long generation);

        void onElectionDeadline(long generation);

        void handleVoteResponse(
                String memberId, long electionTerm, long generation, RequestVoteResponse response);
    }

    private final Object controlLock = new Object();
    private final ElectionTimer electionTimer;
    private final RaftTransport transport;
    private final Port port;

    ElectionDriver(ElectionTimer electionTimer, RaftTransport transport, Port port) {
        this.electionTimer = Objects.requireNonNull(electionTimer, "electionTimer");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.port = Objects.requireNonNull(port, "port");
    }

    void resetElectionDeadline(long generation) {
        synchronized (controlLock) {
            if (!port.isCurrentElectionDeadline(generation)) {
                return;
            }
            electionTimer.reset(generation, port::onElectionDeadline);
        }
    }

    void cancelElectionDeadline() {
        synchronized (controlLock) {
            electionTimer.cancel();
        }
    }

    void sendVoteRequests(List<RaftEffect.VoteWork> voteWork) {
        for (RaftEffect.VoteWork work : voteWork) {
            CompletableFuture<RequestVoteResponse> response;
            try {
                response = Objects.requireNonNull(
                        transport.requestVote(work.memberId(), work.request()), "transport returned a null vote future");
            } catch (RuntimeException exception) {
                continue;
            }
            response.whenComplete((voteResponse, failure) -> {
                if (failure == null && voteResponse != null) {
                    port.handleVoteResponse(work.memberId(), work.request().term(), work.electionGeneration(), voteResponse);
                }
            });
        }
    }
}
