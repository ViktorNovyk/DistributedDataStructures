package com.example.ds.raft.core;

/** State-machine outcome for one completed AppendEntries RPC. */
enum ReplicationResult {
    RETRY_NOW,
    RETRY_LATER,
    IGNORE
}
