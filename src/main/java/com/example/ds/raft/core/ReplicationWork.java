package com.example.ds.raft.core;

import com.example.ds.raft.rpc.AppendEntriesRequest;

/** Immutable AppendEntries work captured under the Raft state lock. */
record ReplicationWork(
        AppendEntriesRequest request, long leadershipGeneration, long nextIndexAtSend, long acknowledgedIndex) {
}
