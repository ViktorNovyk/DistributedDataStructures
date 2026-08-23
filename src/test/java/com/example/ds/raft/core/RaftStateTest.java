package com.example.ds.raft.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class RaftStateTest {

    @Test
    void candidateVotesAndLeaderProgressExistOnlyForTheirActiveRole() {
        RaftState state = new RaftState("n1", Set.of("n1", "n2", "n3"));

        assertTrue(state.nextIndexSnapshot().isEmpty());
        assertTrue(state.matchIndexSnapshot().isEmpty());
        assertThrows(IllegalStateException.class, state::grantedVoteCount);

        state.beginElection();

        assertEquals(Role.CANDIDATE, state.role());
        assertEquals(1, state.grantedVoteCount());
        assertThrows(IllegalStateException.class, () -> state.nextIndex("n2"));

        state.becomeLeader();

        assertEquals(Role.LEADER, state.role());
        assertEquals(Set.of("n2", "n3"), state.nextIndexSnapshot().keySet());
        assertEquals(1L, state.nextIndex("n2"));
        assertEquals(0L, state.matchIndex("n2"));
        assertThrows(IllegalStateException.class, state::grantedVoteCount);
        state.assertInvariants();

        state.becomeFollower("n2");

        assertEquals(Role.FOLLOWER, state.role());
        assertTrue(state.nextIndexSnapshot().isEmpty());
        assertTrue(state.matchIndexSnapshot().isEmpty());
        state.assertInvariants();
    }
}
