package com.example.ds.raft.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The in-memory state-machine projection used by this assignment. Its owner
 * must serialize calls so entries are applied exactly once and in log order.
 */
final class AppliedCommandStore {

    private final List<String> commands = new ArrayList<>();

    void apply(LogEntry entry) {
        commands.add(Objects.requireNonNull(entry, "entry").command());
    }

    long size() {
        return commands.size();
    }

    String commandAt(long index) {
        if (index <= 0 || index > commands.size()) {
            throw new IndexOutOfBoundsException("applied command index is outside the projection: " + index);
        }
        return commands.get(Math.toIntExact(index - 1));
    }

    List<String> snapshot() {
        return List.copyOf(commands);
    }
}
