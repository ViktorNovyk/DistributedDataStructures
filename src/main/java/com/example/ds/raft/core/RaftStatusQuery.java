package com.example.ds.raft.core;

/** Coherent Raft status query surface. */
public interface RaftStatusQuery {

    RaftSnapshot snapshot();
}
