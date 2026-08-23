package com.example.ds.raft.rpc;

import com.example.ds.raft.transport.NetworkPartition;
import java.util.Objects;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Integration-only control surface for blocking one local peer link at a time. */
@RestController
@Profile("integration-test")
@RequestMapping("/private/raft/test/partitions")
public final class IntegrationTestPartitionController {

    private final NetworkPartition partition;

    public IntegrationTestPartitionController(NetworkPartition partition) {
        this.partition = Objects.requireNonNull(partition, "partition");
    }

    @PostMapping
    public ResponseEntity<Void> setPartition(@RequestBody PartitionRequest request) {
        Objects.requireNonNull(request, "request");
        partition.setBlocked(request.peerId(), request.blocked());
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    public record PartitionRequest(String peerId, boolean blocked) {
    }
}
