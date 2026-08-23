# Distributed Data Structures: Raft

This project is an implementation of the Raft consensus protocol.  
It runs a statically configured cluster that replicates string commands into an ordered, in-memory state machine.  

The cluster elects a leader, replicates commands with `AppendEntries`, commits entries after quorum acknowledgement, and applies committed commands in log order.  
It also handles leader isolation, replacement election, conflicting uncommitted entries, and recovery.  
Two end-to-end self-tests exercise the same seven-step partition and recovery scenario: one across Spring contexts and loopback HTTP, and one across Docker containers and a Docker network.

Terminology note: *leader*, *candidate*, *follower*, *quorum*, *term*, *commit index*, `nextIndex`, and `matchIndex` use the standard names from the Raft paper.  
Where a **term** is Raft's monotonically increasing election epoch; a **quorum** is a majority of configured members.  
`RequestVote` and `AppendEntries` are Raft RPC names and this project represents them with `RequestVoteRequest`/`RequestVoteResponse` and `AppendEntriesRequest`/`AppendEntriesResponse` records.

## Contents

- [Features and Scope](#features-and-scope)
- [Architecture](#architecture)
- [Protocol Workflows](#protocol-workflows)
  - [Startup and follower operation](#startup-and-follower-operation)
  - [Leader election](#leader-election)
  - [Command replication and commitment](#command-replication-and-commitment)
  - [Log conflict detection and repair](#log-conflict-detection-and-repair)
  - [Leader failure or network partition](#leader-failure-or-network-partition)
  - [Recovery and convergence](#recovery-and-convergence)
  - [Safety rules](#safety-rules)
- [HTTP API](#http-api)
  - [Public API](#public-api)
  - [Private peer API](#private-peer-api)
- [Configuration](#configuration)
- [Build and Run](#build-and-run)
- [Testing Strategy](#testing-strategy)
  - [Spring-context self-test](#spring-context-self-test)
  - [Docker self-test](#docker-self-test)
- [Requirements Coverage](#requirements-coverage)
- [Limitations and Non-Goals](#limitations-and-non-goals)
- [Project Structure](#project-structure)

## Features and Scope

- Randomized election timeouts, leader election, and higher-term step-down.
- `RequestVote` and `AppendEntries` RPC processing, including heartbeat requests with an empty `entries` list.
- Per-peer log replication, predecessor checks, backoff, and conflicting suffix repair.
- Majority and current-term-based commitment, followed by ordered application to an in-memory command list.
- Public command submission and diagnostic cluster-status endpoints.
- Static membership, leader partition, recovery, and log convergence (eventual agreement with the current leader's committed log).
- Focused JUnit coverage plus Spring-context and Docker acceptance self-tests.

## Architecture

`RaftNode` is the runtime and synchronization boundary.  
It holds one lock while it asks `RaftStateMachine` to update `RaftState`; it then performs the resulting timer, transport, replication, and client-completion effects outside that lock.

<details>
  <summary>📊 <strong>Show the Architecture diagram</strong></summary>

```mermaid
flowchart TB
    Spring["Spring setup<br/>RaftConfiguration<br/>RaftNodeLifecycle"] --> Node
    Client[Client] --> Public["Public HTTP API<br/>RaftController"]
    PeerCaller["Remote peer<br/>outbound Raft call"] --> PrivateLocal["Inbound Raft RPC<br/>PrivateRaftController"]
    Public --> Node["Coordinator and lock boundary<br/>RaftNode"]
    PrivateLocal --> Node

    Node --> Machine["Protocol transitions<br/>RaftStateMachine"]
    Machine --> State["Protocol state<br/>RaftState<br/>term, role, vote, indexes"]
    State --> Log["Replicated log<br/>RaftLog"]
    State --> Store["Application state<br/>AppliedCommandStore"]
    Machine -.-> Node

    Node --> Election["Election runtime<br/>ElectionDriver and ElectionTimer"]
    Node --> Replication["Replication runtime<br/>ReplicationManager and FollowerReplicator"]
    Node --> Pending["Client completion<br/>PendingCommandRegistry"]
    Election --> Transport["Peer transport<br/>RaftTransport<br/>HttpRaftTransport"]
    Replication --> Transport
    Transport --> PrivateRemote["Remote inbound endpoint<br/>PrivateRaftController"]
    PrivateRemote --> PeerTarget["Remote peer<br/>RaftNode"]

    classDef remote fill:#f7f7f7,stroke:#666,stroke-width:1px,stroke-dasharray:5 5
    class PeerCaller,PrivateRemote,PeerTarget remote
```
Solid arrows show calls or ownership. The dotted arrow returns `Transition` and `RaftEffect` values to `RaftNode`.  
The node executes election, replication, and client-completion effects only after releasing its lock.  
Dashed boxes belong to another configured Raft node.

`RaftStateMachine` is the protocol transition engine. Raft's replicated application state machine is the ordered `AppliedCommandStore` list.  
`NetworkPartition` and `IntegrationTestPartitionController` exist only in the `integration-test` profile and support controlled test partitions; they are not production APIs.

</details>

| Area                        | Main classes                                                                              | Responsibility                                                                                        |
|-----------------------------|-------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------|
| Protocol state              | `RaftState`, `RaftStateMachine`, `RaftLog`, `LogEntry`, `Transition`, `RaftEffect`        | Own terms, roles, votes, log, commit and application indexes, and deterministic state transitions.    |
| Runtime coordination        | `RaftNode`, `ElectionDriver`, `ElectionTimer`, `ReplicationManager`, `FollowerReplicator` | Drive timed elections, vote requests, per-peer replication, heartbeats, and stale-callback isolation. |
| Application state           | `AppliedCommandStore`, `PendingCommandRegistry`, `CommandSubmission`                      | Apply committed strings in order and complete or fail the waiting client request.                     |
| HTTP and transport          | `RaftController`, `PrivateRaftController`, `HttpRaftTransport`                            | Separate public client calls from private peer RPCs and send peer requests asynchronously.            |
| Configuration and lifecycle | `RaftProperties`, `RaftConfiguration`, `RaftNodeLifecycle`                                | Validate static membership, create runtime resources, and start/stop the node with Spring.            |

## Protocol Workflows

Each **Code path** links the workflow to its main implementation classes.  
The sequence diagrams group closely related workflows; the numbered steps describe the detailed behavior.

### Startup and follower operation

**Code path:** [`RaftNodeLifecycle`](src/main/java/com/example/ds/raft/config/RaftNodeLifecycle.java) ->
[`RaftNode`](src/main/java/com/example/ds/raft/core/RaftNode.java) ->
[`ElectionDriver`](src/main/java/com/example/ds/raft/core/ElectionDriver.java) ->
[`ElectionTimer`](src/main/java/com/example/ds/raft/core/ElectionTimer.java). Incoming
heartbeats follow [`PrivateRaftController`](src/main/java/com/example/ds/raft/rpc/PrivateRaftController.java) ->
[`RaftNode`](src/main/java/com/example/ds/raft/core/RaftNode.java) ->
[`RaftStateMachine`](src/main/java/com/example/ds/raft/core/RaftStateMachine.java).

1. A new node starts as a follower in term `0`, with an empty log and no vote.
2. `RaftNodeLifecycle` starts consensus and schedules an election deadline chosen from the configured inclusive timeout range.
3. A valid same- or higher-term `AppendEntriesRequest` identifies the leader, returns a candidate or leader to follower, and resets the deadline.
4. An `AppendEntriesRequest` with an empty `entries` list acts as a heartbeat. It carries the leader's term and commit index and resets the follower's election timeout.

### Leader election

**Code path:** [`ElectionTimer`](src/main/java/com/example/ds/raft/core/ElectionTimer.java) ->
[`RaftNode`](src/main/java/com/example/ds/raft/core/RaftNode.java) ->
[`RaftStateMachine`](src/main/java/com/example/ds/raft/core/RaftStateMachine.java) ->
[`ElectionDriver`](src/main/java/com/example/ds/raft/core/ElectionDriver.java) ->
[`HttpRaftTransport`](src/main/java/com/example/ds/raft/transport/HttpRaftTransport.java).

1. When a follower's deadline expires, it becomes a candidate, increments its term, votes for itself, and sends a `RequestVoteRequest` to all peers.
2. A receiver grants at most one vote in a term, only to a configured member whose log is at least as up to date as its own.
3. The candidate becomes leader after votes from a quorum, cancels its election deadline, and immediately starts replication workers.
4. Any RPC or response with a higher term returns the node to follower. A former leader also stops replication and fails pending client requests.

<details>
  <summary>📊 <strong>Show the Leader election diagram</strong></summary>

```mermaid
sequenceDiagram
    participant Life as RaftNodeLifecycle
    participant Timer as ElectionTimer
    participant Driver as ElectionDriver
    participant Node as RaftNode
    participant Core as RaftStateMachine
    participant Runtime as Replication workers
    participant Peer as Peer node

    Life->>Node: start()
    Node->>Driver: ResetElectionDeadline effect
    Driver->>Timer: schedule randomized deadline
    Timer->>Node: onElectionDeadline(generation)
    Node->>Core: start election transition
    Core-->>Node: self-vote and SendVoteRequests effect
    Node->>Driver: sendVoteRequests(...)
    Driver->>Peer: RequestVoteRequest
    Peer-->>Driver: RequestVoteResponse
    Driver->>Node: handleVoteResponse(...)
    Node->>Core: count configured-member vote
    Core-->>Node: ActivateReplication at quorum
    Node->>Runtime: activate leader generation
    Runtime->>Peer: AppendEntriesRequest heartbeat
```
</details>

### Command replication and commitment

**Code path:** [`RaftController`](src/main/java/com/example/ds/raft/api/RaftController.java) ->
[`RaftNode`](src/main/java/com/example/ds/raft/core/RaftNode.java) ->
[`RaftStateMachine`](src/main/java/com/example/ds/raft/core/RaftStateMachine.java) ->
[`ReplicationManager`](src/main/java/com/example/ds/raft/core/ReplicationManager.java) ->
[`FollowerReplicator`](src/main/java/com/example/ds/raft/core/FollowerReplicator.java) ->
[`HttpRaftTransport`](src/main/java/com/example/ds/raft/transport/HttpRaftTransport.java) ->
[`AppliedCommandStore`](src/main/java/com/example/ds/raft/core/AppliedCommandStore.java) and
[`PendingCommandRegistry`](src/main/java/com/example/ds/raft/core/PendingCommandRegistry.java).

1. `POST /public/raft/commands` reaches a leader, which appends the command locally and registers the waiting request. A follower rejects the request.
2. Each `FollowerReplicator` sends the peer's missing suffix with its prior log index and term.
3. Successful responses advance that peer's progress. A rejection moves its `nextIndex` back and retries immediately.
4. The leader moves its **commit index** (the highest known committed log position) to the highest current-term entry replicated by a quorum.
5. All entries up to that index are applied once, in order. The original request completes with `201 Created` only after its entry is applied.

An entry that does not commit before `raft.client-commit-timeout` returns `503 COMMIT_TIMEOUT`; it remains a possible future Raft entry rather than being removed.  
A client that contacts, or waits on, a node that is not leader receives `409 NOT_LEADER` and may get the known leader ID.

### Log conflict detection and repair

**Code path:** [`FollowerReplicator`](src/main/java/com/example/ds/raft/core/FollowerReplicator.java) ->
[`HttpRaftTransport`](src/main/java/com/example/ds/raft/transport/HttpRaftTransport.java) ->
[`PrivateRaftController`](src/main/java/com/example/ds/raft/rpc/PrivateRaftController.java) ->
[`RaftNode`](src/main/java/com/example/ds/raft/core/RaftNode.java) ->
[`RaftStateMachine`](src/main/java/com/example/ds/raft/core/RaftStateMachine.java) ->
[`RaftLog`](src/main/java/com/example/ds/raft/core/RaftLog.java).

1. The leader sends an `AppendEntriesRequest` with the index and term of the entry just before the new suffix.
2. The follower rejects the request if that previous entry does not match. It also refuses to overwrite any committed entry.
3. After a rejection, the leader moves that follower's `nextIndex` backward and retries until both logs have a common prefix.
4. The follower keeps matching entries, removes its conflicting uncommitted suffix, and appends the leader's contiguous suffix.

<details>
  <summary>📊 <strong>Show the Log conflict detection and repair diagram</strong></summary>

```mermaid
sequenceDiagram
    participant Client
    participant API as RaftController
    participant Node as RaftNode
    participant Core as RaftStateMachine
    participant Worker as FollowerReplicator
    participant HTTP as HttpRaftTransport
    participant Follower as Follower node
    participant App as Application state

    Client->>API: POST command
    API->>Node: submitCommand(...)
    Node->>Core: append locally
    Core-->>Node: TriggerReplication effect
    Node->>Worker: trigger()
    loop Until the follower accepts a suffix
        Worker->>Node: buildReplicationWork(...)
        Node->>Core: build from follower nextIndex
        Core-->>Node: ReplicationWork
        Node-->>Worker: AppendEntriesRequest
        Worker->>HTTP: appendEntries(...)
        HTTP->>Follower: POST private append endpoint
        Follower-->>HTTP: AppendEntriesResponse
        HTTP-->>Worker: complete RPC future
        Worker->>Node: handleReplicationResponse(...)
        Node->>Core: update nextIndex and matchIndex
        Core-->>Node: replication result and effects
        alt Predecessor rejected
            Node-->>Worker: RETRY_NOW from an earlier index
        else Append accepted
            Node->>App: apply entries if quorum advanced commit
            Node-->>Worker: RETRY_LATER for next heartbeat
        end
    end
    Node->>App: complete pending request after application
    Node-->>API: pending future completes
    API-->>Client: 201 Created
```
</details>

### Leader failure or network partition

**Code path:** failed peer calls pass through
[`FollowerReplicator`](src/main/java/com/example/ds/raft/core/FollowerReplicator.java) and
[`HttpRaftTransport`](src/main/java/com/example/ds/raft/transport/HttpRaftTransport.java);
replacement election follows [`ElectionTimer`](src/main/java/com/example/ds/raft/core/ElectionTimer.java) ->
[`ElectionDriver`](src/main/java/com/example/ds/raft/core/ElectionDriver.java) ->
[`RaftNode`](src/main/java/com/example/ds/raft/core/RaftNode.java) ->
[`RaftStateMachine`](src/main/java/com/example/ds/raft/core/RaftStateMachine.java).

1. Reachable followers stop receiving heartbeats and begin a new election.
2. A replacement leader can be elected only if the reachable side contains a quorum of the configured members.
3. An isolated old leader may still consider itself leader and append a local command, but it cannot commit the command without majority responses.
4. The waiting client receives `503 COMMIT_TIMEOUT`, unless the node learns a higher term and returns `409 NOT_LEADER` instead.

### Recovery and convergence

**Code path:** [`FollowerReplicator`](src/main/java/com/example/ds/raft/core/FollowerReplicator.java) ->
[`HttpRaftTransport`](src/main/java/com/example/ds/raft/transport/HttpRaftTransport.java) ->
[`PrivateRaftController`](src/main/java/com/example/ds/raft/rpc/PrivateRaftController.java) ->
[`RaftNode`](src/main/java/com/example/ds/raft/core/RaftNode.java) ->
[`RaftStateMachine`](src/main/java/com/example/ds/raft/core/RaftStateMachine.java) ->
[`RaftLog`](src/main/java/com/example/ds/raft/core/RaftLog.java).

1. Restoring communication exposes the old node to the cluster's newer term.
2. The old node becomes a follower and stops its leader replication workers.
3. The current leader retries from a common log prefix and replaces any conflicting uncommitted suffix on the recovered node.
4. Every node eventually has the current leader's committed log. In the acceptance scenario, all nodes contain `msg1` through `msg4`, while `msg5` is absent.

<details>
  <summary>📊 <strong>Show the Recovery and convergence diagram</strong></summary>

```mermaid
sequenceDiagram
    participant Client
    participant Old as OldLeader node
    participant New as NewLeader node
    participant Peer as Reachable follower
    participant Gate as Partition control or network

    Gate->>Old: isolate peer traffic
    Old--xNew: heartbeats and replication fail
    New->>Peer: RequestVoteRequest
    Peer-->>New: vote granted
    Client->>New: submit msg3 and msg4
    New->>Peer: replicate and commit msg3 and msg4
    New-->>Client: 201 Created
    Client->>Old: submit msg5
    alt Old still considers itself leader
        Old--xPeer: replication cannot reach quorum
        Old-->>Client: 503 commit timeout
    else Old already learned a newer term
        Old-->>Client: 409 not leader
    end
    Gate->>Old: restore peer traffic
    New->>Old: AppendEntriesRequest in newer term
    Old->>Old: become follower
    loop Until a common prefix is found
        New->>Old: retry from earlier nextIndex
        Old-->>New: reject or accept
    end
    New->>Old: append missing entries or replace msg5 conflict
```
</details>

### Safety rules

**Code path:** [`RaftStateMachine`](src/main/java/com/example/ds/raft/core/RaftStateMachine.java) ->
[`RaftState`](src/main/java/com/example/ds/raft/core/RaftState.java) ->
[`RaftLog`](src/main/java/com/example/ds/raft/core/RaftLog.java).

- Terms only move forward in memory; stale vote and append RPCs are rejected.
- A node grants at most one vote per term and requires a sufficiently current candidate log.
- An append must match its predecessor before it can change the log.
- Only a configured-member quorum can advance commitment, directly to a current-term entry.
- `lastApplied <= commitIndex <= lastLogIndex`; committed entries apply once and in index order.

## HTTP API

### Public API

| Method and path              | Request              | Success                                                                                                                                   | Relevant failures                                                |
|------------------------------|----------------------|-------------------------------------------------------------------------------------------------------------------------------------------|------------------------------------------------------------------|
| `POST /public/raft/commands` | `{"command":"msg1"}` | `201 Created` with `index`, `term`, `command`, `committed: true`, and `applied: true`                                                     | `400 INVALID_COMMAND`, `409 NOT_LEADER`, or `503 COMMIT_TIMEOUT` |
| `GET /public/raft`           | None                 | `200 OK` with node ID, role, term, leader, commit/application indexes, members, log, applied commands, and leader replication diagnostics | None specific to the endpoint                                    |

Example:

```bash
curl -i -X POST http://localhost:8081/public/raft/commands \
  -H 'Content-Type: application/json' \
  -d '{"command":"msg1"}'
curl http://localhost:8081/public/raft
```

The status response marks each log entry as `committed` and `applied`.  
Its `nextIndex` and `matchIndex` fields contain useful leader diagnostics and are empty on followers and candidates.  
The endpoint is diagnostic; it does not claim a linearizable read guarantee.

### Private peer API

These endpoints are used by `HttpRaftTransport`, not normal clients.

| Method and path                     | Request fields                                                                 | Response fields       |
|-------------------------------------|--------------------------------------------------------------------------------|-----------------------|
| `POST /private/raft/request-vote`   | `term`, `candidateId`, `lastLogIndex`, `lastLogTerm`                           | `term`, `voteGranted` |
| `POST /private/raft/append-entries` | `term`, `leaderId`, `prevLogIndex`, `prevLogTerm`, `entries[]`, `leaderCommit` | `term`, `success`     |

With the `integration-test` profile, `POST /private/raft/test/partitions` accepts `{"peerId":"node-2","blocked":true}` and returns `204 No Content`.  
It controls test traffic only; blocked inbound peer traffic receives `503`.

## Configuration

Every node must receive a complete static membership map, including itself.  
All member URLs must be unique, absolute HTTP(S) base URLs. Offline members still count toward the quorum, so starting a third configured node later is delayed availability, not dynamic membership.

| Property                                  | Default / requirement      | Purpose                                                                           |
|-------------------------------------------|----------------------------|-----------------------------------------------------------------------------------|
| `raft.node-id`                            | Required                   | Local member ID; it must appear in `raft.members`.                                |
| `raft.members.<member-id>`                | At least one required      | Static member-ID to base-URL map, including self.                                 |
| `raft.heartbeat-interval`                 | `100ms`                    | Empty-heartbeat and retry delay; positive and below the minimum election timeout. |
| `raft.election-timeout-min`               | `500ms`                    | Inclusive lower randomized election bound.                                        |
| `raft.election-timeout-max`               | `900ms`                    | Inclusive upper randomized election bound.                                        |
| `raft.peer-rpc-timeout`                   | `200ms`                    | Peer HTTP timeout; positive and below the minimum election timeout.               |
| `raft.client-commit-timeout`              | `2s`                       | Maximum client wait for commit and application.                                   |
| `server.port`                             | Spring Boot default `8080` | HTTP listener port.                                                               |
| `spring.profiles.active=integration-test` | Disabled by default        | Enables internal partition controls for integration tests.                        |

Spring Boot duration syntax such as `100ms` and `2s` is accepted.

## Build and Run

Prerequisites: 
 - JDK 25
 - Maven wrapper is included 
 - Docker Desktop or another available Docker daemon is additionally required for the Docker self-test.

```bash
./mvnw -DskipTests compile
./mvnw test
./mvnw -Dtest=RaftSelfTestIntegrationTest test
./mvnw -Dtest=RaftDockerIntegrationTest test
```

For a quick single-node cluster, start the application with self-only static membership. A one-member cluster has a quorum of one.

```bash
./mvnw spring-boot:run -Dspring-boot.run.arguments='--server.port=8081 --raft.node-id=node-1 --raft.members.node-1=http://localhost:8081'
```

For a local three-node cluster, run one command in each terminal, changing only `server.port` and `raft.node-id` as shown. Each command uses the same full membership map.

```bash
./mvnw spring-boot:run -Dspring-boot.run.arguments='--server.port=8081 --raft.node-id=node-1 --raft.members.node-1=http://localhost:8081 --raft.members.node-2=http://localhost:8082 --raft.members.node-3=http://localhost:8083'
./mvnw spring-boot:run -Dspring-boot.run.arguments='--server.port=8082 --raft.node-id=node-2 --raft.members.node-1=http://localhost:8081 --raft.members.node-2=http://localhost:8082 --raft.members.node-3=http://localhost:8083'
./mvnw spring-boot:run -Dspring-boot.run.arguments='--server.port=8083 --raft.node-id=node-3 --raft.members.node-1=http://localhost:8081 --raft.members.node-2=http://localhost:8082 --raft.members.node-3=http://localhost:8083'
```

Wait for one status response to report `"role":"LEADER"`, then use the public API example above against that node. Commands sent to another node may return `409 NOT_LEADER`.

## Testing Strategy

Focused tests cover state transitions, election and vote handling, `AppendEntries` RPC and heartbeat behavior, log validation and suffix replacement, replication retries, quorum/current-term commitment, ordered application, controller responses, configuration validation, and profile-gated test partition controls.

### Spring-context self-test

`RaftSelfTestIntegrationTest` starts three independently configured Spring application contexts on reserved loopback ports.  
It uses normal public HTTP for commands and status, and the internal partition endpoint to block both directions between the old leader and each peer.  
It polls for up to 15 seconds for each awaited condition and prints `RAFT SELF-TEST PASSED` when successful.

Run it with `./mvnw -Dtest=RaftSelfTestIntegrationTest test`.

### Docker self-test

`RaftDockerIntegrationTest` starts separate Java application containers on a shared Raft network, while preserving a separate mapped client path to each container.  
It disconnects and reconnects the old leader through Docker's network API and runs in the production profile.  
Each awaited condition has a 30-second limit. The test prints `RAFT DOCKER SELF-TEST PASSED` when successful.

`OldLeader` and `NewLeader` are acceptance-scenario labels, not Java classes.
The seven observable steps are:
1. Start `n1` and `n2`; elect one recognized leader while configured `n3` is offline.
2. Submit `msg1` and `msg2`; commit and apply both on the started pair.
3. Start `n3`; catch it up with the first two committed entries.
4. Disconnect `OldLeader`; elect a different leader in a higher term on the reachable pair.
5. Submit `msg3` and `msg4` to `NewLeader`; commit and apply all four entries on the majority side.
6. Submit `msg5` to `OldLeader`; receive `503` or `409`, and never commit or apply it.
7. Reconnect `OldLeader`; confirm it is a follower and `msg5` is absent while every node converges on `msg1` through `msg4`.

Run it with `./mvnw -Dtest=RaftDockerIntegrationTest test`.

| Test                     | Isolation                           | Partition mechanism                 | Main value                                                       |
|--------------------------|-------------------------------------|-------------------------------------|------------------------------------------------------------------|
| Spring-context self-test | Multiple Spring contexts in one JVM | Internal test-only API              | Faster, controlled integration feedback over real loopback HTTP. |
| Docker self-test         | Separate application containers     | Docker network disconnect/reconnect | Packaging, process isolation, and network-recovery realism.      |

## Requirements Coverage

| Requirement                                | Implementation evidence                                                              | Test evidence                                       | Status / note                                            |
|--------------------------------------------|--------------------------------------------------------------------------------------|-----------------------------------------------------|----------------------------------------------------------|
| Raft protocol and referenced chapter scope | [Features and Scope](#features-and-scope), [Protocol Workflows](#protocol-workflows) | Election, append, replication, and commitment tests | Implemented for the assignment scope.                    |
| Static known nodes; no discovery           | `RaftProperties`, `RaftClusterConfig`                                                | Configuration tests; self-tests                     | Implemented; each map includes self.                     |
| No persistence required                    | In-memory `RaftState` and `AppliedCommandStore`                                      | Scope and recovery tests                            | Deliberate in-memory design.                             |
| POST a command to the leader               | [`POST /public/raft/commands`](#public-api)                                          | `RaftControllerTest`; both self-tests               | `201` follows commit and application.                    |
| GET Raft log and node status               | [`GET /public/raft`](#public-api)                                                    | `RaftControllerTest`; both self-tests               | Includes log, role, term, indexes, and applied commands. |
| Seven-step partition and recovery scenario | [Docker self-test](#docker-self-test)                                                | Both acceptance tests                               | Implemented and passed in both environments.             |

## Limitations and Non-Goals

- All Raft and application state is in memory. Restarting a process loses its term, vote, log, commit position, and applied commands.
- Membership is static. The project has no discovery, runtime membership change, or automatic joining; an offline configured node may later return.
- There are no snapshots, log compaction, batching, or conflict-term jump hints. Optional Raft mechanisms such as pre-vote, CheckQuorum, and leader leases are also outside the project scope.
- `COMMIT_TIMEOUT` is not a cancellation or final-outcome guarantee. The entry may remain and could commit later if leadership and quorum permit it.
- The status endpoint is a diagnostic snapshot, not a linearizable read API.

## Project Structure

```text
src/main/java/com/example/ds/
  DemoApplication.java
  raft/
    api/          public command and status HTTP API
    config/       membership, timing, wiring, and lifecycle
    core/         Raft state machine and runtime coordination
    rpc/          private Raft RPC HTTP API
    transport/    asynchronous HTTP transport and test partition gate
src/test/java/com/example/ds/raft/
  *Test.java      focused protocol/API/configuration tests
  RaftSelfTestIntegrationTest.java
  RaftDockerIntegrationTest.java
```
