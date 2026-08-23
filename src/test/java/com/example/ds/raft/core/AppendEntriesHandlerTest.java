package com.example.ds.raft.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.ds.raft.config.RaftProperties;
import com.example.ds.raft.rpc.AppendEntriesRequest;
import com.example.ds.raft.rpc.RequestVoteRequest;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AppendEntriesHandlerTest {

    @Test
    void rejectsStaleTermWithoutChangingStateAndHigherTermDemotesTheReceiver() {
        RaftNode node = node();
        assertTrue(node.handleRequestVote(new RequestVoteRequest(2, "n2", 0, 0)).voteGranted());
        node.handleAppendEntries(request(2, "n2", 0, 0, List.of(), 0));
        node.forceRoleForTest(Role.LEADER);
        RaftSnapshot beforeStaleRequest = node.snapshot();

        assertFalse(node.handleAppendEntries(request(1, "n3", 0, 0, List.of(), 0)).success());
        assertEquals(beforeStaleRequest, node.snapshot());

        assertTrue(node.handleAppendEntries(request(3, "n3", 0, 0, List.of(), 0)).success());
        RaftSnapshot snapshot = node.snapshot();
        assertEquals(Role.FOLLOWER, snapshot.role());
        assertEquals(3, snapshot.currentTerm());
        assertEquals("n3", snapshot.leaderId());
        assertNull(snapshot.votedFor());
    }

    @Test
    void equalTermAppendEntriesDemotesCandidateAndLeader() {
        RaftNode candidate = node();
        candidate.forceRoleForTest(Role.CANDIDATE);
        long candidateGeneration = candidate.snapshot().electionGeneration();

        assertFalse(candidate.handleAppendEntries(request(0, "unknown", 0, 0, List.of(), 0)).success());
        assertEquals(Role.CANDIDATE, candidate.snapshot().role());
        assertEquals(candidateGeneration, candidate.snapshot().electionGeneration());

        assertTrue(candidate.handleAppendEntries(request(0, "n2", 0, 0, List.of(), 0)).success());
        assertEquals(Role.FOLLOWER, candidate.snapshot().role());

        RaftNode leader = node();
        leader.forceRoleForTest(Role.LEADER);
        assertTrue(leader.handleAppendEntries(request(0, "n2", 0, 0, List.of(), 0)).success());
        assertEquals(Role.FOLLOWER, leader.snapshot().role());
    }

    @Test
    void rejectsMissingOrMismatchedPredecessorWithoutMutatingTheLog() {
        RaftNode node = nodeWithLog();
        List<LogEntry> originalLog = node.snapshot().log();
        long generation = node.snapshot().electionGeneration();

        assertFalse(node.handleAppendEntries(request(1, "n2", 3, 1, List.of(), 0)).success());
        assertFalse(node.handleAppendEntries(request(1, "n2", 2, 7, List.of(), 0)).success());

        assertEquals(originalLog, node.snapshot().log());
        assertEquals(generation + 2, node.snapshot().electionGeneration());
    }

    @Test
    void duplicateDeliveryIsIdempotentAndMatchingPrefixCanReceiveAnAppend() {
        RaftNode node = nodeWithLog();
        AppendEntriesRequest duplicate = request(1, "n2", 1, 1, List.of(new LogEntry(2, 1, "two")), 0);

        assertTrue(node.handleAppendEntries(duplicate).success());
        assertTrue(node.handleAppendEntries(duplicate).success());
        assertTrue(node.handleAppendEntries(request(
                1, "n2", 2, 1, List.of(new LogEntry(3, 2, "three")), 0)).success());
        assertEquals(List.of(
                new LogEntry(1, 1, "one"),
                new LogEntry(2, 1, "two"),
                new LogEntry(3, 2, "three")), node.snapshot().log());
    }

    @Test
    void conflictingEntryReplacesItsCompleteUncommittedSuffix() {
        RaftNode node = nodeWithLog();
        node.handleAppendEntries(request(
                1,
                "n2",
                2,
                1,
                List.of(new LogEntry(3, 1, "old-three"), new LogEntry(4, 1, "old-four")),
                0));

        assertTrue(node.handleAppendEntries(request(
                2,
                "n3",
                1,
                1,
                List.of(new LogEntry(2, 2, "new-two"), new LogEntry(3, 2, "new-three")),
                0)).success());

        assertEquals(List.of(
                new LogEntry(1, 1, "one"),
                new LogEntry(2, 2, "new-two"),
                new LogEntry(3, 2, "new-three")), node.snapshot().log());
    }

    @Test
    void heartbeatOrShorterMatchingRequestNeverTruncatesTheSuffix() {
        RaftNode node = nodeWithLog();
        node.handleAppendEntries(request(
                1, "n2", 2, 1, List.of(new LogEntry(3, 1, "three")), 0));

        assertTrue(node.handleAppendEntries(request(1, "n2", 2, 1, List.of(), 0)).success());
        assertTrue(node.handleAppendEntries(request(
                1, "n2", 1, 1, List.of(new LogEntry(2, 1, "two")), 0)).success());
        assertEquals(3, node.snapshot().log().size());
        assertEquals(new LogEntry(3, 1, "three"), node.snapshot().log().get(2));
    }

    @Test
    void heartbeatCommitPropagationIsCappedByTheLocalLogAndAppliesInOrder() {
        RaftNode node = node();
        node.handleAppendEntries(request(
                1,
                "n2",
                0,
                0,
                List.of(new LogEntry(1, 1, "one"), new LogEntry(2, 1, "two"), new LogEntry(3, 1, "three")),
                0));

        assertTrue(node.handleAppendEntries(request(1, "n2", 3, 1, List.of(), 2)).success());
        assertEquals(2, node.snapshot().commitIndex());
        assertEquals(2, node.snapshot().lastApplied());
        assertEquals(List.of("one", "two"), node.snapshot().appliedCommands());

        assertTrue(node.handleAppendEntries(request(1, "n2", 3, 1, List.of(), 99)).success());
        assertEquals(3, node.snapshot().commitIndex());
        assertEquals(3, node.snapshot().lastApplied());
        assertEquals(List.of("one", "two", "three"), node.snapshot().appliedCommands());
    }

    @Test
    void rejectsAConflictingEntryThatWouldOverwriteTheCommittedPrefix() {
        RaftNode node = nodeWithLog();
        node.handleAppendEntries(request(1, "n2", 2, 1, List.of(), 2));

        assertFalse(node.handleAppendEntries(request(
                2, "n3", 0, 0, List.of(new LogEntry(1, 2, "replacement")), 0)).success());

        assertEquals(List.of(new LogEntry(1, 1, "one"), new LogEntry(2, 1, "two")), node.snapshot().log());
        assertEquals(2, node.snapshot().commitIndex());
        assertEquals(List.of("one", "two"), node.snapshot().appliedCommands());
    }

    private static RaftNode nodeWithLog() {
        RaftNode node = node();
        node.handleAppendEntries(request(
                1,
                "n2",
                0,
                0,
                List.of(new LogEntry(1, 1, "one"), new LogEntry(2, 1, "two")),
                0));
        return node;
    }

    private static AppendEntriesRequest request(
            long term, String leaderId, long previousIndex, long previousTerm, List<LogEntry> entries, long leaderCommit) {
        return new AppendEntriesRequest(term, leaderId, previousIndex, previousTerm, entries, leaderCommit);
    }

    private static RaftNode node() {
        RaftProperties properties = new RaftProperties();
        properties.setNodeId("n1");
        properties.setMembers(Map.of(
                "n1", URI.create("http://127.0.0.1:8081"),
                "n2", URI.create("http://127.0.0.1:8082"),
                "n3", URI.create("http://127.0.0.1:8083")));
        return RaftNodeTestFactory.create(properties);
    }

}
