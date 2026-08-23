package com.example.ds.raft.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class RaftLogTest {

    @Test
    void exposesOneBasedIndexesAndEmptyLogBoundary() {
        RaftLog log = new RaftLog();

        assertEquals(0, log.lastIndex());
        assertEquals(0, log.lastTerm());
        assertEquals(0, log.termAt(0));
        assertTrue(log.matches(0, 0));
        assertEquals(List.of(), log.entriesFrom(1));
        assertThrows(IndexOutOfBoundsException.class, () -> log.entryAt(0));
    }

    @Test
    void appendsOnlyTheNextLogicalIndexAndProvidesFreshnessComparison() {
        RaftLog log = seededLog();

        assertEquals(new LogEntry(2, 2, "two"), log.entryAt(2));
        assertEquals(new RaftLog.LogPosition(2, 2), log.freshness());
        assertTrue(log.isAtLeastAsUpToDateAs(1, 3));
        assertTrue(log.isAtLeastAsUpToDateAs(2, 2));
        assertFalse(log.isAtLeastAsUpToDateAs(1, 2));
        assertFalse(log.isAtLeastAsUpToDateAs(99, 1));
        assertThrows(IllegalArgumentException.class, () -> log.append(new LogEntry(4, 2, "gap")));
    }

    @Test
    void duplicateLeaderDeliveryIsIdempotent() {
        RaftLog log = seededLog();

        RaftLog.AppendResult result = log.appendFromLeader(
                1, 1, List.of(new LogEntry(2, 2, "two")));

        assertEquals(new RaftLog.AppendResult(true, false), result);
        assertEquals(List.of(new LogEntry(1, 1, "one"), new LogEntry(2, 2, "two")), log.snapshot());
    }

    @Test
    void appendsAfterMatchingPrefix() {
        RaftLog log = seededLog();

        RaftLog.AppendResult result = log.appendFromLeader(
                2, 2, List.of(new LogEntry(3, 3, "three"), new LogEntry(4, 3, "four")));

        assertEquals(new RaftLog.AppendResult(true, true), result);
        assertEquals(4, log.lastIndex());
        assertEquals(3, log.lastTerm());
    }

    @Test
    void rejectsMismatchedPredecessorWithoutMutatingTheLog() {
        RaftLog log = seededLog();

        RaftLog.AppendResult result = log.appendFromLeader(2, 1, List.of(new LogEntry(3, 2, "three")));

        assertEquals(new RaftLog.AppendResult(false, false), result);
        assertEquals(2, log.lastIndex());
    }

    @Test
    void replacesAConflictingEntryAndItsEntireSuffix() {
        RaftLog log = new RaftLog();
        log.appendAll(List.of(
                new LogEntry(1, 1, "one"),
                new LogEntry(2, 1, "old-two"),
                new LogEntry(3, 1, "old-three")));

        log.appendFromLeader(1, 1, List.of(
                new LogEntry(2, 2, "new-two"),
                new LogEntry(3, 2, "new-three")));

        assertEquals(List.of(
                new LogEntry(1, 1, "one"),
                new LogEntry(2, 2, "new-two"),
                new LogEntry(3, 2, "new-three")), log.snapshot());
    }

    @Test
    void heartbeatOrShorterMatchingRequestDoesNotTruncateSuffix() {
        RaftLog log = seededLog();
        log.append(new LogEntry(3, 2, "three"));

        log.appendFromLeader(2, 2, List.of());
        log.appendFromLeader(1, 1, List.of(new LogEntry(2, 2, "two")));

        assertEquals(3, log.lastIndex());
        assertEquals(new LogEntry(3, 2, "three"), log.entryAt(3));
    }

    @Test
    void rejectsNonContiguousIncomingEntriesBeforeChangingTheLog() {
        RaftLog log = seededLog();

        assertThrows(IllegalArgumentException.class, () -> log.appendFromLeader(
                2, 2, List.of(new LogEntry(4, 2, "gap"))));

        assertEquals(2, log.lastIndex());
    }

    private static RaftLog seededLog() {
        RaftLog log = new RaftLog();
        log.append(new LogEntry(1, 1, "one"));
        log.append(new LogEntry(2, 2, "two"));
        return log;
    }
}
