package com.example.ds.raft.core;

import com.example.ds.raft.rpc.RequestVoteRequest;
import java.util.List;

/** External work requested by a locked Raft protocol transition. */
sealed interface RaftEffect permits RaftEffect.ResetElectionDeadline,
        RaftEffect.CancelElectionDeadline,
        RaftEffect.SendVoteRequests,
        RaftEffect.ActivateReplication,
        RaftEffect.TriggerReplication,
        RaftEffect.ActivatePendingCommand,
        RaftEffect.CompleteAppliedCommands,
        RaftEffect.FailPendingCommands,
        RaftEffect.StopReplication {

    record ResetElectionDeadline(long electionGeneration) implements RaftEffect {
    }

    record CancelElectionDeadline() implements RaftEffect {
    }

    record SendVoteRequests(List<VoteWork> voteRequests) implements RaftEffect {
        public SendVoteRequests {
            voteRequests = List.copyOf(voteRequests);
        }
    }

    record ActivateReplication(long leadershipGeneration) implements RaftEffect {
    }

    record TriggerReplication() implements RaftEffect {
    }

    record ActivatePendingCommand(LogEntry entry) implements RaftEffect {
    }

    record CompleteAppliedCommands(List<LogEntry> entries) implements RaftEffect {
        public CompleteAppliedCommands {
            entries = List.copyOf(entries);
        }
    }

    record FailPendingCommands(String leaderId) implements RaftEffect {
    }

    record StopReplication() implements RaftEffect {
    }

    record VoteWork(String memberId, RequestVoteRequest request, long electionGeneration) {
    }
}
