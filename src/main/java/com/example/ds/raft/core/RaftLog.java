package com.example.ds.raft.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A mutable, one-based Raft log. Callers must provide synchronization when the
 * log is shared; {@code RaftNode} will own that synchronization in Milestone 2.
 */
public final class RaftLog {

    private final List<LogEntry> entries = new ArrayList<>();

    public long lastIndex() {
        return entries.size();
    }

    public long lastTerm() {
        return entries.isEmpty() ? 0 : entries.getLast().term();
    }

    public LogPosition freshness() {
        return new LogPosition(lastIndex(), lastTerm());
    }

    public LogEntry entryAt(long index) {
        if (index <= 0 || index > lastIndex()) {
            throw new IndexOutOfBoundsException("log index is outside the retained log: " + index);
        }
        return entries.get(Math.toIntExact(index - 1));
    }

    /** Index zero is the empty-log boundary and has term zero. */
    public long termAt(long index) {
        if (index == 0) {
            return 0;
        }
        return entryAt(index).term();
    }

    public boolean matches(long index, long term) {
        return index >= 0 && term >= 0 && index <= lastIndex() && termAt(index) == term;
    }

    public boolean isAtLeastAsUpToDateAs(long candidateLastIndex, long candidateLastTerm) {
        if (candidateLastIndex < 0 || candidateLastTerm < 0) {
            throw new IllegalArgumentException("log freshness values must not be negative");
        }
        return candidateLastTerm > lastTerm()
                || (candidateLastTerm == lastTerm() && candidateLastIndex >= lastIndex());
    }

    public void append(LogEntry entry) {
        Objects.requireNonNull(entry, "entry");
        if (entry.index() != lastIndex() + 1) {
            throw new IllegalArgumentException("new entry index must immediately follow the log");
        }
        entries.add(entry);
    }

    /** Appends only a contiguous suffix following the local log. */
    public void appendAll(List<LogEntry> suffix) {
        validateSequence(suffix, lastIndex() + 1);
        entries.addAll(suffix);
    }

    /**
     * Applies a leader's suffix after a matching predecessor. Existing entries
     * are retained unless an incoming entry has the same index and a different
     * term, in which case that entry and every following entry are replaced.
     */
    public AppendResult appendFromLeader(long prevLogIndex, long prevLogTerm, List<LogEntry> incomingEntries) {
        if (prevLogIndex < 0 || prevLogTerm < 0) {
            throw new IllegalArgumentException("previous log position must not be negative");
        }
        List<LogEntry> incoming = List.copyOf(Objects.requireNonNull(incomingEntries, "incomingEntries"));
        validateSequence(incoming, prevLogIndex + 1);
        if (!matches(prevLogIndex, prevLogTerm)) {
            return new AppendResult(false, false);
        }

        boolean changed = false;
        for (LogEntry incomingEntry : incoming) {
            if (incomingEntry.index() <= lastIndex()) {
                LogEntry localEntry = entryAt(incomingEntry.index());
                if (localEntry.term() == incomingEntry.term()) {
                    if (!localEntry.command().equals(incomingEntry.command())) {
                        throw new IllegalArgumentException("matching index and term must have the same command");
                    }
                    continue;
                }
                truncateFrom(incomingEntry.index());
                changed = true;
            }
            entries.add(incomingEntry);
            changed = true;
        }
        return new AppendResult(true, changed);
    }

    public List<LogEntry> entriesFrom(long startIndex) {
        if (startIndex <= 0 || startIndex > lastIndex() + 1) {
            throw new IndexOutOfBoundsException("suffix start is outside the log boundary: " + startIndex);
        }
        return List.copyOf(entries.subList(Math.toIntExact(startIndex - 1), entries.size()));
    }

    public List<LogEntry> snapshot() {
        return List.copyOf(entries);
    }

    private void truncateFrom(long firstIndexToRemove) {
        entries.subList(Math.toIntExact(firstIndexToRemove - 1), entries.size()).clear();
    }

    private static void validateSequence(List<LogEntry> sequence, long expectedFirstIndex) {
        long expectedIndex = expectedFirstIndex;
        for (LogEntry entry : Objects.requireNonNull(sequence, "sequence")) {
            Objects.requireNonNull(entry, "log entries must not contain nulls");
            if (entry.index() != expectedIndex) {
                throw new IllegalArgumentException("log entries must have contiguous one-based indices");
            }
            expectedIndex++;
        }
    }

    public record LogPosition(long index, long term) {
    }

    public record AppendResult(boolean predecessorMatches, boolean changed) {
    }
}
