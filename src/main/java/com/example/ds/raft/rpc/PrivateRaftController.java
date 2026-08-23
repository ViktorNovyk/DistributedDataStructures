package com.example.ds.raft.rpc;

import com.example.ds.raft.core.RaftRpcHandler;
import com.example.ds.raft.transport.NetworkPartition;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Private peer-to-peer Raft receiver endpoints. */
@RestController
@RequestMapping("/private/raft")
public final class PrivateRaftController {

    private final RaftRpcHandler rpcHandler;
    private final NetworkPartition networkPartition;

    public PrivateRaftController(RaftRpcHandler rpcHandler) {
        this(rpcHandler, NetworkPartition.unrestricted());
    }

    @Autowired
    public PrivateRaftController(RaftRpcHandler rpcHandler, ObjectProvider<NetworkPartition> networkPartition) {
        this(rpcHandler, networkPartition.getIfAvailable(NetworkPartition::unrestricted));
    }

    private PrivateRaftController(RaftRpcHandler rpcHandler, NetworkPartition networkPartition) {
        this.rpcHandler = Objects.requireNonNull(rpcHandler, "rpcHandler");
        this.networkPartition = Objects.requireNonNull(networkPartition, "networkPartition");
    }

    @PostMapping("/request-vote")
    public RequestVoteResponse requestVote(@RequestBody RequestVoteRequest request) {
        rejectBlockedInboundTraffic(request.candidateId());
        return rpcHandler.handleRequestVote(request);
    }

    @PostMapping("/append-entries")
    public AppendEntriesResponse appendEntries(@RequestBody AppendEntriesRequest request) {
        rejectBlockedInboundTraffic(request.leaderId());
        return rpcHandler.handleAppendEntries(request);
    }

    private void rejectBlockedInboundTraffic(String peerId) {
        if (!networkPartition.allowsInbound(peerId)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "peer traffic is partitioned");
        }
    }
}
