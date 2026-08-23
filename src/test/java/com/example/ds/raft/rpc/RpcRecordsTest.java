package com.example.ds.raft.rpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.ds.raft.core.LogEntry;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RpcRecordsTest {

    @Test
    void requestVoteRecordsRejectInvalidTermsIdsAndFreshnessIndexes() {
        assertThrows(IllegalArgumentException.class, () -> new RequestVoteRequest(-1, "n1", 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new RequestVoteRequest(1, " ", 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new RequestVoteRequest(1, "n1", -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new RequestVoteResponse(-1, false));
    }

    @Test
    void appendEntriesOwnsAnImmutableContiguousEntrySequence() {
        List<LogEntry> mutableEntries = new ArrayList<>(List.of(new LogEntry(2, 1, "two")));
        AppendEntriesRequest request = new AppendEntriesRequest(1, "n1", 1, 1, mutableEntries, 0);
        mutableEntries.clear();

        assertEquals(List.of(new LogEntry(2, 1, "two")), request.entries());
        assertThrows(UnsupportedOperationException.class, () -> request.entries().add(new LogEntry(3, 1, "three")));
        assertThrows(IllegalArgumentException.class, () -> new AppendEntriesRequest(
                1, "n1", 1, 1, List.of(new LogEntry(3, 1, "gap")), 0));
        assertThrows(IllegalArgumentException.class, () -> new AppendEntriesResponse(-1, false));
    }
}
