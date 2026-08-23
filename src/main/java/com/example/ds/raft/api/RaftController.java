package com.example.ds.raft.api;

import com.example.ds.raft.core.CommandSubmission;
import com.example.ds.raft.core.CommitTimeoutException;
import com.example.ds.raft.core.LogEntry;
import com.example.ds.raft.core.NotLeaderException;
import com.example.ds.raft.core.RaftClusterConfig;
import com.example.ds.raft.core.RaftCommandService;
import com.example.ds.raft.core.RaftSnapshot;
import com.example.ds.raft.core.RaftStatusQuery;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public command and diagnostic HTTP surface. */
@RestController
@RequestMapping("/public/raft")
public final class RaftController {

    private final RaftCommandService commandService;
    private final RaftStatusQuery statusQuery;
    private final List<String> members;

    public RaftController(RaftCommandService commandService, RaftStatusQuery statusQuery, RaftClusterConfig clusterConfig) {
        this.commandService = Objects.requireNonNull(commandService, "commandService");
        this.statusQuery = Objects.requireNonNull(statusQuery, "statusQuery");
        members = List.copyOf(Objects.requireNonNull(clusterConfig, "clusterConfig").memberIds());
    }

    @PostMapping("/commands")
    public Object submitCommand(@RequestBody(required = false) CommandRequest request) {
        if (request == null || request.command() == null || request.command().isBlank()) {
            return ResponseEntity.badRequest().body(RaftErrorResponse.invalidCommand());
        }

        try {
            CommandSubmission submission = commandService.submitCommand(request.command());
            if (submission.completion().isDone()) {
                return submission.completion()
                        .<ResponseEntity<?>>handle((entry, error) -> error == null
                                ? ResponseEntity.status(HttpStatus.CREATED).body(commandResponse(entry))
                                : errorResponse(unwrap(error)))
                        .join();
            }
            return submission.completion()
                    .<ResponseEntity<?>>thenApply(entry -> ResponseEntity.status(HttpStatus.CREATED).body(commandResponse(entry)))
                    .exceptionally(error -> errorResponse(unwrap(error)));
        } catch (RuntimeException exception) {
            return errorResponse(exception);
        }
    }

    @GetMapping
    public RaftStatusResponse status() {
        RaftSnapshot snapshot = statusQuery.snapshot();
        List<RaftLogEntryResponse> log = snapshot.log().stream()
                .map(entry -> logEntryResponse(entry, snapshot.commitIndex(), snapshot.lastApplied()))
                .toList();
        return new RaftStatusResponse(
                snapshot.nodeId(),
                snapshot.role().name(),
                snapshot.currentTerm(),
                snapshot.leaderId(),
                snapshot.commitIndex(),
                snapshot.lastApplied(),
                members,
                log,
                snapshot.appliedCommands(),
                snapshot.nextIndex(),
                snapshot.matchIndex());
    }

    private static CommandResponse commandResponse(LogEntry entry) {
        return new CommandResponse(entry.index(), entry.term(), entry.command(), true, true);
    }

    private static RaftLogEntryResponse logEntryResponse(LogEntry entry, long commitIndex, long lastApplied) {
        return new RaftLogEntryResponse(
                entry.index(), entry.term(), entry.command(), entry.index() <= commitIndex, entry.index() <= lastApplied);
    }

    private static ResponseEntity<?> errorResponse(Throwable error) {
        if (error instanceof NotLeaderException notLeader) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(RaftErrorResponse.notLeader(notLeader.leaderId()));
        }
        if (error instanceof CommitTimeoutException timeout) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(RaftErrorResponse.commitTimeout(timeout.index(), timeout.term()));
        }
        if (error instanceof IllegalArgumentException) {
            return ResponseEntity.badRequest().body(RaftErrorResponse.invalidCommand());
        }
        throw new CompletionException(error);
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
