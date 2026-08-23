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

class RequestVoteHandlerTest {

    @Test
    void rejectsStaleTermsWithoutChangingStateAndHigherTermsClearVoteAndLeader() {
        RaftNode node = node();
        node.handleAppendEntries(new AppendEntriesRequest(2, "n2", 0, 0, List.of(), 0));
        RaftSnapshot beforeStaleRequest = node.snapshot();

        assertFalse(node.handleRequestVote(new RequestVoteRequest(1, "n3", 0, 0)).voteGranted());
        assertEquals(beforeStaleRequest, node.snapshot());

        assertTrue(node.handleRequestVote(new RequestVoteRequest(3, "n3", 0, 0)).voteGranted());
        RaftSnapshot snapshot = node.snapshot();
        assertEquals(3, snapshot.currentTerm());
        assertEquals("n3", snapshot.votedFor());
        assertNull(snapshot.leaderId());
        assertEquals(Role.FOLLOWER, snapshot.role());
    }

    @Test
    void grantsOnlyOneCandidatePerTermButAllowsAnIdempotentRepeatVote() {
        RaftNode node = node();

        assertTrue(node.handleRequestVote(new RequestVoteRequest(1, "n2", 0, 0)).voteGranted());
        long generationAfterFirstGrant = node.snapshot().electionGeneration();
        assertTrue(node.handleRequestVote(new RequestVoteRequest(1, "n2", 0, 0)).voteGranted());
        assertEquals(generationAfterFirstGrant + 1, node.snapshot().electionGeneration());
        assertFalse(node.handleRequestVote(new RequestVoteRequest(1, "n3", 0, 0)).voteGranted());
        assertEquals("n2", node.snapshot().votedFor());
    }

    @Test
    void higherTermRequestClearsAPriorVoteEvenWhenTheNewCandidateIsNotFreshEnough() {
        RaftNode node = nodeWithLog();
        assertTrue(node.handleRequestVote(new RequestVoteRequest(2, "n2", 2, 2)).voteGranted());

        assertFalse(node.handleRequestVote(new RequestVoteRequest(3, "n3", 1, 2)).voteGranted());

        assertEquals(3, node.snapshot().currentTerm());
        assertNull(node.snapshot().votedFor());
        assertNull(node.snapshot().leaderId());
    }

    @Test
    void rejectsAnUnconfiguredCandidateWithoutResettingTheElectionDeadline() {
        RaftNode node = node();
        long generation = node.snapshot().electionGeneration();

        assertFalse(node.handleRequestVote(new RequestVoteRequest(0, "unknown", 0, 0)).voteGranted());

        assertEquals(generation, node.snapshot().electionGeneration());
        assertNull(node.snapshot().votedFor());
    }

    @Test
    void appliesTheLexicographicLastTermThenLastIndexFreshnessRestriction() {
        assertFalse(nodeWithLog().handleRequestVote(new RequestVoteRequest(1, "n2", 99, 1)).voteGranted());
        assertFalse(nodeWithLog().handleRequestVote(new RequestVoteRequest(1, "n2", 1, 2)).voteGranted());
        assertTrue(nodeWithLog().handleRequestVote(new RequestVoteRequest(1, "n2", 2, 2)).voteGranted());
        assertTrue(nodeWithLog().handleRequestVote(new RequestVoteRequest(1, "n2", 3, 2)).voteGranted());
        assertTrue(nodeWithLog().handleRequestVote(new RequestVoteRequest(1, "n2", 0, 3)).voteGranted());
    }

    @Test
    void resetsTheElectionDeadlineOnlyWhenGrantingAVote() {
        RaftNode node = nodeWithLog();
        long initialGeneration = node.snapshot().electionGeneration();

        node.handleRequestVote(new RequestVoteRequest(1, "n2", 1, 2));
        assertEquals(initialGeneration, node.snapshot().electionGeneration());

        node.handleRequestVote(new RequestVoteRequest(1, "n2", 2, 2));
        assertEquals(initialGeneration + 1, node.snapshot().electionGeneration());
    }

    private static RaftNode nodeWithLog() {
        RaftNode node = node();
        node.handleAppendEntries(new AppendEntriesRequest(
                1,
                "n2",
                0,
                0,
                List.of(new LogEntry(1, 2, "one"), new LogEntry(2, 2, "two")),
                0));
        return node;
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
