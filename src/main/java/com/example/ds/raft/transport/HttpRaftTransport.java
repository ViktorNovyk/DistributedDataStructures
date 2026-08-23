package com.example.ds.raft.transport;

import com.example.ds.raft.config.RaftProperties;
import com.example.ds.raft.rpc.AppendEntriesRequest;
import com.example.ds.raft.rpc.AppendEntriesResponse;
import com.example.ds.raft.rpc.RequestVoteRequest;
import com.example.ds.raft.rpc.RequestVoteResponse;
import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import org.springframework.web.client.RestClient;

/** HTTP peer transport. Connection, timeout, decoding, and non-2xx failures complete exceptionally. */
public final class HttpRaftTransport implements RaftTransport {

    private static final String REQUEST_VOTE_PATH = "/private/raft/request-vote";
    private static final String APPEND_ENTRIES_PATH = "/private/raft/append-entries";

    private final Map<String, URI> members;
    private final RestClient client;
    private final Executor executor;
    private final long timeoutNanos;
    private final NetworkPartition networkPartition;

    public HttpRaftTransport(RaftProperties properties, RestClient client, Executor executor) {
        this(properties, client, executor, NetworkPartition.unrestricted());
    }

    public HttpRaftTransport(
            RaftProperties properties, RestClient client, Executor executor, NetworkPartition networkPartition) {
        Objects.requireNonNull(properties, "properties").validate();
        members = properties.getMembers();
        this.client = Objects.requireNonNull(client, "client");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.networkPartition = Objects.requireNonNull(networkPartition, "networkPartition");
        timeoutNanos = properties.getPeerRpcTimeout().toNanos();
    }

    @Override
    public CompletableFuture<RequestVoteResponse> requestVote(String memberId, RequestVoteRequest request) {
        return post(memberId, REQUEST_VOTE_PATH, request, RequestVoteResponse.class);
    }

    @Override
    public CompletableFuture<AppendEntriesResponse> appendEntries(String memberId, AppendEntriesRequest request) {
        return post(memberId, APPEND_ENTRIES_PATH, request, AppendEntriesResponse.class);
    }

    private <T> CompletableFuture<T> post(String memberId, String path, Object request, Class<T> responseType) {
        if (!networkPartition.allowsOutbound(memberId)) {
            return CompletableFuture.failedFuture(new PeerUnavailableException(memberId));
        }
        URI target = endpoint(memberId, path);
        return CompletableFuture.supplyAsync(() -> {
                    T response = client.post().uri(target).body(request).retrieve().body(responseType);
                    if (response == null) {
                        throw new IllegalStateException("peer returned an empty Raft response");
                    }
                    return response;
                }, executor)
                .orTimeout(timeoutNanos, java.util.concurrent.TimeUnit.NANOSECONDS);
    }

    private URI endpoint(String memberId, String path) {
        URI member = members.get(memberId);
        if (member == null) {
            throw new IllegalArgumentException("member is not configured: " + memberId);
        }
        return member.resolve(path);
    }

    private static final class PeerUnavailableException extends RuntimeException {

        private PeerUnavailableException(String memberId) {
            super("peer traffic is partitioned: " + memberId);
        }
    }
}
