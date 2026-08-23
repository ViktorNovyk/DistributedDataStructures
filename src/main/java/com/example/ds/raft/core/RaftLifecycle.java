package com.example.ds.raft.core;

/** Lifecycle surface for a Raft node. */
public interface RaftLifecycle {

    void start();

    void stop();

    boolean isRunning();
}
