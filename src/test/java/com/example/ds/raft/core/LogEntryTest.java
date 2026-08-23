package com.example.ds.raft.core;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class LogEntryTest {

    @Test
    void rejectsInvalidIndexTermAndCommand() {
        assertThrows(IllegalArgumentException.class, () -> new LogEntry(0, 1, "command"));
        assertThrows(IllegalArgumentException.class, () -> new LogEntry(1, -1, "command"));
        assertThrows(IllegalArgumentException.class, () -> new LogEntry(1, 1, "  "));
    }
}
