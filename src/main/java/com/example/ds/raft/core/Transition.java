package com.example.ds.raft.core;

import java.util.List;

/** A synchronous state transition and its ordered, post-lock effects. */
record Transition<R>(R result, List<RaftEffect> effects) {

    Transition {
        effects = List.copyOf(effects);
    }
}
